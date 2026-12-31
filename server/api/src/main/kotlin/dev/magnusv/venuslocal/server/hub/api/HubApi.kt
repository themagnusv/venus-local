package dev.magnusv.venuslocal.server.hub.api

import dev.magnusv.venuslocal.core.hubapi.BackupUpdateDto
import dev.magnusv.venuslocal.core.hubapi.BackupUpdateResultDto
import dev.magnusv.venuslocal.core.hubapi.ErrorDto
import dev.magnusv.venuslocal.core.hubapi.HealthDto
import dev.magnusv.venuslocal.core.hubapi.LogPageDto
import dev.magnusv.venuslocal.core.hubapi.HubDiscovery
import dev.magnusv.venuslocal.core.hubapi.IncidentDto
import dev.magnusv.venuslocal.core.hubapi.MqttCommandDto
import dev.magnusv.venuslocal.core.hubapi.MqttReplyDto
import dev.magnusv.venuslocal.core.hubapi.MqttStatusDto
import dev.magnusv.venuslocal.server.LogBuffer
import dev.magnusv.venuslocal.server.cloud.BackupStore
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.db.EnergyUnit
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.peer.PeerJoin
import dev.magnusv.venuslocal.server.hub.peer.PeerLink
import dev.magnusv.venuslocal.server.hub.history.Outages
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.sse.SSE
import dev.magnusv.venuslocal.server.api.DeviceApi
import dev.magnusv.venuslocal.server.api.ServerApi
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.httpMethod
import io.ktor.http.HttpMethod
import dev.magnusv.venuslocal.server.api.auth.ApiAuth
import dev.magnusv.venuslocal.server.api.auth.sessionRoutes
import io.ktor.server.request.contentLength
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/**
 * HTTP API for the app (and anything else on the LAN):
 *
 * - `GET /api/v1/health`
 * - `GET /api/v1/devices`
 * - `GET /api/v1/devices/{id}/samples?from=&to=&points=`: chart data (instants, ISO-8601)
 * - `GET /api/v1/devices/{id}/energy?period=day|month|year|total&date=YYYY-MM-DD`: statistics
 * - `GET /api/v1/devices/{id}/bms/latest`: the newest BMS reading (404 when there's none)
 * - `GET /api/v1/devices/{id}/bms?from=&to=&points=`: BMS history, averaged per bucket like samples
 * - `GET /api/v1/devices/{id}/outages?from=&to=`: grid outages (no `to`: still going on; `toKnown`
 *   false: the data stops at `to` before the grid came back)
 * - `GET /api/v1/events?device=&from=&limit=`: newest first; `params` are the values in the texts
 * - `GET /api/v1/log?after=&limit=`: the server's console lines after sequence number `after`
 *   (0: the newest `limit`), oldest first; ask again with `next`
 * - `GET /api/v1/devices/{key}/mqtt`: the battery's last status answer over MQTT (404 when the hub
 *   has no MQTT link to it)
 * - `POST /api/v1/devices/{key}/mqtt`: send one request (`{"payload":"cd=59,led=0"}`) and get the
 *   battery's answer plus a status read right after it; queued behind every other request
 * - `GET /api/v1/incidents`: battery failures the server noticed, newest first, each with its summary
 *   (the full log of the hour before is next to it in `data/incidents/<id>/log.jsonl`)
 * - `POST /api/v1/backups/{devid}`: bring the battery's stored configuration backup in line with
 *   the battery (the app sends what it reads over Bluetooth). 404 until the vendor app has uploaded
 *   a backup, or when the stand-in cloud is off.
 *
 * Access is checked by [auth]: the API token as a bearer header, or a signed-in browser session.
 */
class HubApi(
    private val repository: HistoryRepository,
    private val zone: ZoneId,
    /** Who may use the API; null: open. */
    private val auth: ApiAuth?,
    private val backups: BackupStore? = null,
    private val mqtt: MqttGateway? = null,
    private val log: (String) -> Unit = {},
    /** Where the incident recorder keeps what happened around each battery failure. */
    private val incidentsDir: java.nio.file.Path? = null,
    private val logs: LogBuffer? = null,
    /** API v2 for batteries controlled through the hub; null without the MQTT broker. */
    private val devices: DeviceApi? = null,
    /** The server itself: setup check, info, activity, integrations, active alerts, support package. */
    private val server: ServerApi? = null,
    /** With a second server: whether the batteries are on that one. */
    private val role: PairRole = PairRole(),
    /** The second server's questions; null without one. */
    private val peer: PeerLink? = null,
    /** Takes in a second machine while the installer has an invitation open. */
    private val join: PeerJoin? = null,
) {
    fun start(port: Int): EmbeddedServer<*, *> =
        embeddedServer(
            CIO,
            configure = {
                connector { this.port = port }
                // Stopping for an update: open requests (the web page's live views stay open) get a
                // moment, not Ktor's default 5 s, so the server is back sooner.
                shutdownGracePeriod = 200
                shutdownTimeout = 1_000
            },
        ) { module() }.start(wait = false)

    fun Application.module() {
        installApi(auth)
        if (role.paired) intercept(ApplicationCallPipeline.Plugins) {
            if (call.request.httpMethod == HttpMethod.Get || !TO_BATTERY.containsMatchIn(call.request.path()) || !role.onPeer) return@intercept
            call.respond(HttpStatusCode.Conflict, ErrorDto("The battery is connected to the other server"))
            finish()
        }
        routing {
            auth?.let { sessionRoutes(it) }
            devices?.let { api -> with(api) { deviceRoutes() } }
            server?.let { api -> with(api) { serverRoutes() } }
            route("/api/v1") {
                get("/health") { call.respond(HealthDto(ok = true, zone = zone.id, service = HubDiscovery.SERVICE, peer = peer?.url)) }

                join?.let { door ->
                    post(PeerJoin.PATH.removePrefix("/api/v1")) {
                        val size = call.request.contentLength()
                        if (size == null || size > PeerJoin.MAX_REQUEST) return@post call.respond(HttpStatusCode.PayloadTooLarge, ErrorDto("too large"))
                        val request = call.receive<ByteArray>()
                        val reply = withContext(Dispatchers.IO) { door.serve(request) }
                        if (reply == null) call.respond(HttpStatusCode.Forbidden, ErrorDto("no invitation with this code"))
                        else call.respondBytes(reply)
                    }
                }

                peer?.let { link ->
                    post(PeerLink.PATH.removePrefix("/api/v1")) {
                        val size = call.request.contentLength()
                        if (size == null || size > PeerLink.MAX_REQUEST) return@post call.respond(HttpStatusCode.PayloadTooLarge, ErrorDto("too large"))
                        val request = call.receive<ByteArray>()
                        val reply = withContext(Dispatchers.IO) { link.serve(request) }
                        if (reply == null) call.respond(HttpStatusCode.Forbidden, ErrorDto("not sealed with this server's PEER_SECRET"))
                        else call.respondBytes(reply)
                    }
                }

                get("/devices") {
                    call.respond(repository.devices().map { it.toDto() })
                }

                get("/devices/{id}/outages") {
                    val id = call.parameters["id"]!!
                    val to = call.instant("to") ?: Instant.now()
                    val from = call.instant("from") ?: to.minus(1, ChronoUnit.DAYS)
                    require(from.isBefore(to)) { "from must be before to" }
                    // A day around the range too, so an outage crossing its edges shows its real start and end.
                    val now = Instant.now()
                    val rows = repository.activityChanges(id, from.minus(1, ChronoUnit.DAYS), minOf(to.plus(1, ChronoUnit.DAYS), now))
                    val outages = Outages.from(rows, now).filter { (it.to ?: Instant.MAX) >= from && it.from < to }
                    call.respond(outages.map { it.toDto() })
                }

                get("/devices/{id}/samples") {
                    val id = call.parameters["id"]!!
                    val to = call.instant("to") ?: Instant.now()
                    val from = call.instant("from") ?: to.minus(1, ChronoUnit.DAYS)
                    require(from.isBefore(to)) { "from must be before to" }
                    val points = call.parameters["points"]?.toIntOrNull()?.coerceIn(10, 2000) ?: 500
                    call.respond(repository.samples(id, from, to, points).map { it.toDto() })
                }

                get("/devices/{id}/bms/latest") {
                    val latest = repository.latestBms(call.parameters["id"]!!)
                    if (latest == null) call.respond(HttpStatusCode.NotFound, ErrorDto("no BMS reading for this device"))
                    else call.respond(latest.toDto())
                }

                get("/devices/{id}/bms") {
                    val id = call.parameters["id"]!!
                    val to = call.instant("to") ?: Instant.now()
                    val from = call.instant("from") ?: to.minus(1, ChronoUnit.DAYS)
                    require(from.isBefore(to)) { "from must be before to" }
                    val points = call.parameters["points"]?.toIntOrNull()?.coerceIn(10, 2000) ?: 300
                    call.respond(repository.bms(id, from, to, points).map { it.toDto() })
                }

                get("/log") {
                    val after = call.parameters["after"]?.toLongOrNull() ?: 0L
                    val limit = call.parameters["limit"]?.toIntOrNull() ?: 300
                    call.respond(logs?.page(after, limit) ?: LogPageDto(emptyList(), after))
                }

                get("/devices/{id}/energy") {
                    val id = call.parameters["id"]!!
                    val period = StatsPeriod.parse(call.parameters["period"])
                    val date = call.parameters["date"]?.let(LocalDate::parse) ?: LocalDate.now(zone)
                    val range = period.range(date, zone) { repository.firstSample(id) }
                    val buckets = repository.energy(id, range.first, range.second, period.bucket, zone)
                    call.respond(energyDto(period, range.first, range.second, buckets))
                }

                get("/devices/{key}/mqtt") {
                    val id = mqttId(call.parameters["key"]!!)
                    val status = id?.let { mqtt?.status(it) }
                    if (status == null) call.respond(HttpStatusCode.NotFound, ErrorDto("no MQTT status for this device"))
                    else call.respond(status.toDto())
                }

                post("/devices/{key}/mqtt") {
                    val key = call.parameters["key"]!!
                    val id = mqttId(key) ?: return@post call.respond(HttpStatusCode.NotFound, ErrorDto("no MQTT link to this device"))
                    val payload = call.receive<MqttCommandDto>().payload.trim()
                    val reply = withContext(Dispatchers.IO) { mqtt!!.command(id, payload) }
                    log("hub: mqtt $key <- $payload -> ${reply.answer ?: "no answer"}")
                    call.respond(MqttReplyDto(reply.answer, reply.status?.toDto()))
                }

                get("/incidents") {
                    val dir = incidentsDir
                    val found = if (dir == null || !java.nio.file.Files.isDirectory(dir)) emptyList()
                    else withContext(Dispatchers.IO) {
                        java.nio.file.Files.list(dir).use { s -> s.toList() }
                            .filter { java.nio.file.Files.isRegularFile(it.resolve("summary.md")) }
                            .sortedByDescending { it.fileName.toString() }
                            .map { IncidentDto(it.fileName.toString(), java.nio.file.Files.readString(it.resolve("summary.md"))) }
                    }
                    call.respond(found)
                }

                post("/backups/{devid}") {
                    val devid = call.parameters["devid"]!!
                    val update = call.receive<BackupUpdateDto>()
                    val patched = backups?.update(devid, update.fields)
                    if (patched == null) {
                        call.respond(HttpStatusCode.NotFound, ErrorDto("no backup stored for this device"))
                        return@post
                    }
                    if (patched.changed.isNotEmpty()) log("hub: backup for $devid updated (${patched.changed.joinToString()})")
                    call.respond(BackupUpdateResultDto(patched.changed, patched.missing))
                }

                get("/events") {
                    val limit = call.parameters["limit"]?.toIntOrNull()?.coerceIn(1, 500) ?: 50
                    call.respond(repository.events(call.parameters["device"], limit, call.instant("from")).map { it.toDto() })
                }
            }
        }
    }

    private companion object {
        /** What reaches the battery; names and removals only change the records. */
        val TO_BATTERY = Regex("^/api/(v1/devices/[^/]+/mqtt|v2/devices/[^/]+/(settings|mode|schedule|clock)(/.*)?)$")
    }

    private suspend fun mqttId(key: String): String? {
        val gateway = mqtt ?: return null
        val devices = withContext(Dispatchers.IO) { runCatching { repository.devices().size }.getOrDefault(0) }
        return gateway.idFor(key, devices)
    }

    private fun MqttGateway.Status.toDto() = MqttStatusDto(payload, Instant.ofEpochMilli(at).toString(), online)

    private fun io.ktor.server.application.ApplicationCall.instant(name: String): Instant? =
        parameters[name]?.let {
            try { Instant.parse(it) } catch (e: DateTimeParseException) { throw IllegalArgumentException("$name: ISO-8601 instant expected") }
        }
}

/**
 * What every route here relies on: JSON, SSE, error replies and [auth]: a bearer token, or a browser
 * session (changes also need the [ApiAuth.CSRF_HEADER] header). The health check and signing in are open.
 * Whether access is needed is asked on every call, so a password chosen in the page applies at once.
 */
internal fun Application.installApi(auth: ApiAuth?) {
    install(ContentNegotiation) { json(Json { encodeDefaults = true; explicitNulls = false }) }
    install(SSE)
    install(StatusPages) {
        exception<NotFoundException> { call, e -> call.respond(HttpStatusCode.NotFound, DeviceApi.notFound(e)) }
        exception<BadRequestException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorDto(e.message ?: "bad request")) }
        exception<IllegalArgumentException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorDto(e.message ?: "bad request")) }
    }
    if (auth != null) intercept(ApplicationCallPipeline.Plugins) {
        if (!auth.required) return@intercept
        val path = call.request.path()
        val method = call.request.httpMethod
        if (path == "/api/v1/health" && method == HttpMethod.Get) return@intercept
        // Sealed with PEER_SECRET instead: only the other server can write or read it.
        if ((path == PeerLink.PATH || path == PeerJoin.PATH) && method == HttpMethod.Post) return@intercept
        if (path == "/api/v2/session" || (path == "/api/v2/session/password" && method == HttpMethod.Post)) return@intercept
        if (auth.bearerOk(call.request.header("Authorization"))) return@intercept
        if (auth.sessionOk(call.request.cookies[ApiAuth.COOKIE])) {
            val reads = call.request.httpMethod == HttpMethod.Get || call.request.httpMethod == HttpMethod.Head
            if (reads || call.request.header(ApiAuth.CSRF_HEADER) != null) return@intercept
            call.respond(HttpStatusCode.Forbidden, ErrorDto("Changes from a browser need the ${ApiAuth.CSRF_HEADER} header"))
        } else {
            call.respond(HttpStatusCode.Unauthorized, ErrorDto("missing or wrong token"))
        }
        finish()
    }
}

/** Statistics views, like the vendor app's Day / Month / Year / Total tabs. */
enum class StatsPeriod(val bucket: EnergyUnit) {
    Day(EnergyUnit.Hour), Month(EnergyUnit.Day), Year(EnergyUnit.Month), Total(EnergyUnit.Year);

    /** Start and end of the period containing [date], in [zone]. */
    fun range(date: LocalDate, zone: ZoneId, firstSample: () -> Instant?): Pair<Instant, Instant> = when (this) {
        Day -> date.atStartOfDay(zone).toInstant() to date.plusDays(1).atStartOfDay(zone).toInstant()
        Month -> date.withDayOfMonth(1).let { it.atStartOfDay(zone).toInstant() to it.plusMonths(1).atStartOfDay(zone).toInstant() }
        Year -> date.withDayOfYear(1).let { it.atStartOfDay(zone).toInstant() to it.plusYears(1).atStartOfDay(zone).toInstant() }
        Total -> (firstSample() ?: Instant.now()) to Instant.now()
    }

    companion object {
        fun parse(raw: String?): StatsPeriod =
            entries.firstOrNull { it.name.equals(raw ?: "day", ignoreCase = true) }
                ?: throw IllegalArgumentException("period: one of day, month, year, total")
    }
}
