package dev.magnusv.venuslocal.server.hub.peer

import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.db.SyncRows
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The link to the second server for the same batteries. Each server asks the other one every
 * [everyMillis] for what it doesn't have yet ([PeerRequest]) and answers the same question ([serve]).
 * There is no leader: whoever was away catches up by asking from where it left off, a few minutes
 * earlier to be sure, and rows it already has are skipped.
 */
class PeerLink(
    val url: String,
    secret: String,
    private val repository: HistoryRepository,
    private val role: PairRole,
    private val gateway: MqttGateway?,
    private val dataDir: Path,
    private val version: String,
    private val log: (String) -> Unit,
    /** The other server went away or came back; already stored as an event. */
    private val publish: (Alert) -> Unit = {},
    /** Files this server keeps to itself; see [PeerFiles]. */
    keepsFile: (name: String) -> Boolean = { false },
    /** A settings or password file was replaced by the other server's newer one. */
    fileTaken: (name: String) -> Unit = {},
    private val everyMillis: Long = 10_000,
    private val lookMillis: Long = 1_000,
    private val lostAfterMillis: Long = 180_000,
) {
    /** For the server page. [problem] is why there is no contact, null while there is. */
    data class Status(
        val url: String,
        val reachable: Boolean,
        val lastContact: Instant?,
        val version: String?,
        val problem: String?,
        /** Rows are still being fetched after an outage or at the start. */
        val catchingUp: Boolean,
        /** How far the other server's clock is ahead, in milliseconds. */
        val clockAheadMillis: Long?,
    )

    private val seal = PeerSeal(secret)
    private val self = UUID.randomUUID().toString()
    private val host = URI(url).host ?: url
    private val stateFile = dataDir.resolve("peer-state.json")
    private val files = PeerFiles(dataDir, keepsFile, fileTaken)
    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build()

    /** Up to where the other server's rows are here, per battery (epoch milliseconds). */
    @Serializable
    internal data class Cursors(val samples: Map<String, Long> = emptyMap(), val bms: Map<String, Long> = emptyMap(), val events: Long = 0)

    private var cursors = Cursors()
    @Volatile private var askNow = true
    @Volatile private var status = Status(url, false, null, null, "Not reached yet", true, null)

    fun status(): Status = status

    // Before the first question can come in: a newcomer mustn't hand out its files as the newest.
    init { prepare() }

    fun start(scope: CoroutineScope) {
        log("peer: second server at $url")
        scope.launch(Dispatchers.IO) {
            val startedAt = System.nanoTime()
            var contactAt = startedAt
            var saidGone = reportedGone()
            var told = files.stamp()
            var next = startedAt
            while (isActive) {
                val now = System.nanoTime()
                if (askNow || now - next >= 0) {
                    askNow = false
                    val failure = runCatching { pull() }.exceptionOrNull()
                    if (failure == null) {
                        contactAt = System.nanoTime()
                        if (saidGone) { report(back = true); saidGone = false }
                    } else {
                        val problem = failure as? PeerProblem ?: PeerProblem("No answer (${failure::class.simpleName})")
                        if (status.problem != problem.message) log("peer: $host: ${problem.message}")
                        status = status.copy(reachable = false, problem = problem.message)
                        if (!saidGone && (System.nanoTime() - contactAt) / 1_000_000 >= lostAfterMillis) { report(back = false); saidGone = true }
                    }
                    next = System.nanoTime() + everyMillis * 1_000_000
                }
                // A battery may fetch its backup from the other server seconds after it changed here.
                val stamp = files.stamp()
                if (stamp != told && status.reachable) {
                    if (runCatching { exchange(PeerRequest(PROTOCOL, self, changed = true)) }.isSuccess) told = stamp
                }
                delay(lookMillis)
            }
        }
    }

    /** Where it left off, unless this server lost its history since. */
    private fun prepare() {
        val known = repository.syncDevices().map { it.id }.toSet()
        val stored = runCatching { Json.decodeFromString<Cursors>(Files.readString(stateFile)) }.getOrNull()
        cursors = stored?.let { c ->
            val kept = c.samples.keys.filter { it in known && repository.firstSample(it) != null }.toSet()
            Cursors(c.samples.filterKeys { it in kept }, c.bms.filterKeys { it in kept }, if (kept.isEmpty()) 0 else c.events)
        } ?: Cursors()
        files.newcomer = known.isEmpty()
    }

    /** Fetches everything the other server has and this one doesn't, page by page. */
    internal fun pull() {
        var from = cursors.earlier()
        while (true) {
            val sentAt = System.currentTimeMillis()
            val reply = exchange(PeerRequest(PROTOCOL, self, samplesFrom = from.samples, bmsFrom = from.bms, eventsFrom = from.events, files = files.marks()))
            val ahead = reply.now - (sentAt + System.currentTimeMillis()) / 2
            role.peerSays(reply.answeredAgo, winsTie = self < reply.server)
            gateway?.learn(reply.topics)
            repository.importRows(
                SyncRows(
                    reply.devices.map { it.toRow() }, reply.removed.mapValues { Instant.ofEpochMilli(it.value) },
                    reply.samples.map { it.toRow() }, reply.bms.map { it.toRow() }, reply.events.map { it.toRow() },
                ),
            )
            files.take(reply.files)
            val reached = Cursors(
                from.samples + reply.samples.groupBy { it.d }.mapValues { (_, rows) -> rows.maxOf { it.t } },
                from.bms + reply.bms.groupBy { it.d }.mapValues { (_, rows) -> rows.maxOf { it.t } },
                maxOf(from.events, reply.events.maxOfOrNull { it.t } ?: 0),
            )
            // Imported first, then remembered: a crash in between only fetches a page twice.
            val done = !reply.more || reached == from
            save(cursors.furthest(reached))
            status = Status(url, true, Instant.now(), reply.version, null, !done, ahead)
            if (done) break
            from = reached
        }
        // From here on this server's files are as good as the other one's.
        if (files.newcomer && repository.syncDevices().isNotEmpty()) files.newcomer = false
    }

    /**
     * The other server's question, sealed; null when it isn't sealed with this server's secret. Nothing
     * is taken over from a request, so one that is sent again by someone else changes nothing.
     */
    fun serve(sealed: ByteArray): ByteArray? {
        val request = seal.openRequest(sealed)?.let { JSON.decodeFromString<PeerRequest>(it.decodeToString()) } ?: return null
        val head = PeerReply(PROTOCOL, self, version = version, now = System.currentTimeMillis())
        val reply = when {
            request.v != PROTOCOL || request.server == self -> head
            request.changed -> head.also { askNow = true }
            else -> answer(request, head)
        }
        return seal.sealReply(JSON.encodeToString(reply).toByteArray(), sealed)
    }

    private fun answer(request: PeerRequest, head: PeerReply): PeerReply {
        val devices = repository.syncDevices()
        fun from(map: Map<String, Long>, id: String) = Instant.ofEpochMilli(map[id] ?: 0)
        var room = PAGE
        val samples = devices.flatMap { d -> if (room <= 0) emptyList() else repository.samplesFrom(d.id, from(request.samplesFrom, d.id), room).also { room -= it.size } }
        var bmsRoom = PAGE
        val bms = devices.flatMap { d -> if (bmsRoom <= 0) emptyList() else repository.bmsFrom(d.id, from(request.bmsFrom, d.id), bmsRoom).also { bmsRoom -= it.size } }
        val events = repository.eventsFrom(Instant.ofEpochMilli(request.eventsFrom), PAGE)
        return head.copy(
            answeredAgo = role.answeredMillisAgo,
            topics = gateway?.topics?.sorted().orEmpty(),
            devices = devices.map { it.toRecord() },
            removed = repository.removedDevices().mapValues { it.value.toEpochMilli() },
            samples = samples.map { it.toRecord() }, bms = bms.map { it.toRecord() }, events = events.map { it.toRecord() },
            more = room <= 0 || bmsRoom <= 0 || events.size >= PAGE,
            files = files.newerThan(request.files),
        )
    }

    private fun exchange(request: PeerRequest): PeerReply {
        val sealed = seal.sealRequest(JSON.encodeToString(request).toByteArray())
        val response = http.send(
            HttpRequest.newBuilder(URI("$url$PATH")).timeout(Duration.ofSeconds(20)).POST(HttpRequest.BodyPublishers.ofByteArray(sealed)).build(),
            HttpResponse.BodyHandlers.ofByteArray(),
        )
        when (response.statusCode()) {
            200 -> Unit
            403 -> throw PeerProblem("The other server has another PEER_SECRET")
            401, 404 -> throw PeerProblem("The other server isn't set up for a second one (PEER_URL, PEER_SECRET), or runs an older version")
            else -> throw PeerProblem("The other server answers with an error (${response.statusCode()})")
        }
        val reply = seal.openReply(response.body(), sealed)?.let { JSON.decodeFromString<PeerReply>(it.decodeToString()) }
            ?: throw PeerProblem("The answer isn't from the other server")
        if (reply.server == self) throw PeerProblem("PEER_URL is this server's own address")
        if (reply.v != PROTOCOL) throw PeerProblem("The other server runs version ${reply.version}, which doesn't fit this one")
        return reply
    }

    private class PeerProblem(override val message: String) : Exception(message)

    private fun save(next: Cursors) {
        if (next == cursors && Files.exists(stateFile)) return
        cursors = next
        val temp = stateFile.resolveSibling("${stateFile.fileName}.tmp")
        runCatching {
            Files.writeString(temp, Json.encodeToString(next))
            Files.move(temp, stateFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { log("peer: can't save ${stateFile.fileName}: $it") }
    }

    /** Whether the last thing said about the other server, before a restart too, is that it's gone. */
    private fun reportedGone(): Boolean = runCatching {
        repository.events(null, 20, kinds = setOf(AlertKind.OtherServerDown.name, AlertKind.OtherServerBack.name))
            .firstOrNull { it.params["server"] == host }?.kind == AlertKind.OtherServerDown.name
    }.getOrDefault(false)

    /** Names the server: the other one gets this event too, and there "the other server" would be wrong. */
    private fun report(back: Boolean) {
        val alert = Alert(
            null, "Venus Local", if (back) AlertKind.OtherServerBack else AlertKind.OtherServerDown, if (back) Severity.Info else Severity.Warning,
            if (back) "Server $host is back" else "Server $host doesn't answer",
            if (back) "Both servers run again." else "The batteries have only one server now.", Instant.now(), mapOf("server" to host),
        )
        log("peer: ${alert.title}")
        runCatching { repository.insertEvent(null, alert.at, alert.kind.name, alert.severity.name.lowercase(), alert.title, alert.message, alert.params) }
            .onFailure { log("peer: storing an alert failed: $it") }
        publish(alert)
    }

    /** Rows can be stored a little after their time; asking from earlier costs only skipped duplicates. */
    private fun Cursors.earlier() = Cursors(
        samples.mapValues { maxOf(0, it.value - OVERLAP) }, bms.mapValues { maxOf(0, it.value - OVERLAP) }, maxOf(0, events - EVENTS_OVERLAP),
    )

    private fun Cursors.furthest(other: Cursors): Cursors {
        fun merge(a: Map<String, Long>, b: Map<String, Long>) = (a.keys + b.keys).associateWith { maxOf(a[it] ?: 0, b[it] ?: 0) }
        return Cursors(merge(samples, other.samples), merge(bms, other.bms), maxOf(events, other.events))
    }

    companion object {
        const val PATH = "/api/v1/peer/sync"
        const val SETTINGS_FILE = PeerFiles.SETTINGS
        const val PASSWORD_FILE = PeerFiles.PASSWORD
        /** More than any request; checked before it is opened. */
        const val MAX_REQUEST = 256 * 1024
        internal const val PAGE = 5_000
        private const val OVERLAP = 10 * 60_000L
        /** Incidents are stored with the time they began. */
        private const val EVENTS_OVERLAP = 24 * 3_600_000L
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }
    }
}
