package dev.magnusv.venuslocal.server.cloud

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The hub's side of the batteries' MQTT link (docs/mqtt-protocol.md).
 *
 * - Keeps each battery's link alive the way the vendor cloud does: asks for its status (`cd=01`)
 *   shortly after it connects and then every [pollSeconds]. Left alone, a battery on a silent broker
 *   restarts itself every 20-30 minutes.
 * - Remembers each battery's last status answer.
 * - Sends the app's requests. Everything sent to the batteries, polls included, goes through one
 *   queue: one request at a time, [gapMillis] after the previous one ended, the answer awaited for up
 *   to [answerMillis] and never resent. Firmware 148 locks up when requests pile up.
 */
class MqttGateway(
    private val publish: (topic: String, payload: String) -> Unit,
    private val console: (String) -> Unit,
    private val pollSeconds: Long = 60,
    /** Remembers the batteries' topics across restarts; a battery only reveals them when it connects. */
    private val topicsFile: Path? = null,
    /** `deviceKey=topicId` pairs for hubs with more than one battery (MQTT_IDS). */
    private val pairs: Map<String, String> = emptyMap(),
    private val gapMillis: Long = 2_000,
    private val answerMillis: Long = 8_000,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Decisions the broker log can't show (a request that went unanswered, who asked), for the debug log. */
    private val event: (kind: String, fields: Map<String, String>) -> Unit = { _, _ -> },
    /** With a second server: whether the batteries are on that one. */
    private val role: PairRole = PairRole(),
) {
    private class Battery(val requestTopic: String) {
        @Volatile var status: String? = null
        @Volatile var statusAt = 0L
        /** When we last sent a poll, so the broker's echo of it isn't taken for the battery's own. */
        @Volatile var ownPollAt = 0L
    }

    private class Waiter(val id: String, val command: Int) {
        val answer = CompletableFuture<String>()
    }

    /** By topic id (`a1B2c3D4e5F6g7H8i9J0k1L2`). */
    private val batteries = ConcurrentHashMap<String, Battery>()
    private val queue = ReentrantLock(true)
    @Volatile private var waiter: Waiter? = null
    private var lastEndedAt = 0L
    private val scheduler = Executors.newSingleThreadScheduledExecutor { Thread(it, "mqtt-poll").apply { isDaemon = true } }

    fun start() {
        topicsFile?.takeIf(Files::exists)?.let { file ->
            Files.readAllLines(file).filter { isRequestTopic(it) }.forEach { batteries.putIfAbsent(idOf(it), Battery(it)) }
        }
        if (pollSeconds > 0) {
            scheduler.scheduleWithFixedDelay({ if (!role.onPeer) batteries.keys.forEach { poll(it) } }, pollSeconds, pollSeconds, TimeUnit.SECONDS)
        }
    }

    /** Every message on the broker, as the recorder receives it. */
    fun onMessage(topic: String, text: String) {
        val now = clock()
        if (isRequestTopic(topic)) {
            if (text.trim() == POLL) onBatteryPoll(topic, now)
            return
        }
        if (!isAnswerTopic(topic)) return
        val id = idOf(topic)
        val battery = batteries[id] ?: return
        if (isStatus(text)) {
            battery.status = text
            battery.statusAt = now
            role.answered()
        }
        waiter?.takeIf { it.id == id && answers(it.command, text) }?.answer?.complete(text)
    }

    /** A `cd=01` on a request topic that we didn't just send: the battery announcing itself on connect. */
    private fun onBatteryPoll(topic: String, now: Long) {
        val id = idOf(topic)
        val known = batteries[id]
        if (known != null && now - known.ownPollAt < OWN_ECHO_MILLIS) return
        if (known == null) {
            batteries[id] = Battery(topic)
            saveTopics()
            console("mqtt   battery found on $topic; polling every $pollSeconds s")
        }
        if (pollSeconds > 0) scheduler.schedule({ poll(id) }, ANSWER_DELAY_MILLIS, TimeUnit.MILLISECONDS)
    }

    private fun poll(id: String) {
        runCatching { request(id, POLL) }.onFailure { console("mqtt   poll of $id failed: ${it.message}") }
    }

    /** The batteries' request topics, for the other server: it can ask them before they announce themselves there. */
    val topics: Set<String> get() = batteries.values.map { it.requestTopic }.toSet()

    /** Topics the other server knows. */
    fun learn(topics: Collection<String>) {
        val new = topics.filter { isRequestTopic(it) && !batteries.containsKey(idOf(it)) }
        if (new.isEmpty()) return
        new.forEach { batteries.putIfAbsent(idOf(it), Battery(it)) }
        saveTopics()
    }

    /** Topic ids of the batteries seen so far. */
    val ids: Set<String> get() = batteries.keys.toSet()

    /**
     * The battery behind an app's device key: from [pairs], or the only battery there is when the hub
     * knows at most one device. Null when it can't tell.
     */
    fun idFor(deviceKey: String, knownDevices: Int): String? =
        pairs[deviceKey.lowercase()]?.takeIf { batteries.containsKey(it) }
            ?: batteries.keys.singleOrNull()?.takeIf { knownDevices <= 1 && pairs.isEmpty() }

    data class Status(val payload: String, val at: Long, val online: Boolean)

    fun status(id: String): Status? {
        val battery = batteries[id] ?: return null
        val payload = battery.status ?: return null
        val offlineAfter = maxOf(pollSeconds * 3, MIN_OFFLINE_SECONDS) * 1000
        return Status(payload, battery.statusAt, clock() - battery.statusAt < offlineAfter)
    }

    /** [answer] to the command, then a fresh status read (both null when unanswered). */
    data class Reply(val answer: String?, val status: Status?)

    /**
     * Sends one app request. Writes are followed by a status read, so the caller can check that the
     * battery took the change; reads return their answer only.
     */
    fun command(id: String, payload: String): Reply {
        val command = commandOf(payload) ?: throw IllegalArgumentException("payload must start with cd=<number>")
        require(command in ALLOWED) { "cd=$command isn't allowed through the hub" }
        require(batteries.containsKey(id)) { "unknown battery $id" }
        val answer = request(id, payload)
        if (command in READS) return Reply(answer, null)
        val before = batteries[id]?.statusAt ?: 0L
        val fresh = request(id, POLL)
        return Reply(answer, if (fresh != null) status(id)?.takeIf { it.at > before } else null)
    }

    /** Sends [payload] once and waits for the matching answer; null when none came in time. */
    fun request(id: String, payload: String): String? {
        val queuedAt = clock()
        return queue.withLock { send(id, payload, queuedAt) }
    }

    private fun send(id: String, payload: String, queuedAt: Long): String? {
        val battery = batteries[id] ?: return null
        val wait = lastEndedAt + gapMillis - clock()
        if (wait > 0) Thread.sleep(wait)
        val w = Waiter(id, commandOf(payload) ?: 0)
        waiter = w
        return try {
            if (payload == POLL) battery.ownPollAt = clock()
            val sentAt = clock()
            publish(battery.requestTopic, payload)
            val answer = runCatching { w.answer.get(answerMillis, TimeUnit.MILLISECONDS) }.getOrNull()
            event(
                if (answer != null) "mqtt-answered" else "mqtt-unanswered",
                mapOf("battery" to id, "payload" to payload, "ms" to (clock() - sentAt).toString(), "queuedMs" to (sentAt - queuedAt).toString()),
            )
            answer
        } finally {
            waiter = null
            lastEndedAt = clock()
        }
    }

    private fun saveTopics() {
        val file = topicsFile ?: return
        runCatching { Files.write(file, batteries.values.map { it.requestTopic }.sorted()) }
            .onFailure { console("mqtt   can't save battery topics to $file: ${it.message}") }
    }

    companion object {
        const val POLL = "cd=01"
        private const val ANSWER_DELAY_MILLIS = 1_000L
        /** Our own request comes back to us within this; it isn't the battery announcing itself. */
        private const val OWN_ECHO_MILLIS = 3_000L
        private const val MIN_OFFLINE_SECONDS = 180L

        /**
         * What the app may send. Left out on purpose: 5 factory reset, 9/20 module firmware, 18/19
         * meter (the meter status hung Control 148), 23 parallel operation.
         */
        val ALLOWED = setOf(1, 2, 3, 4, 10, 11, 14, 15, 16, 26, 30, 42, 43, 55, 56, 59, 63)
        private val READS = setOf(1, 10, 14, 26, 42)

        /** `marstek_energy/VNSE3-0/App/<id>/ctrl` (or `hame_energy/...` on older firmware). */
        fun isRequestTopic(topic: String): Boolean = topic.split('/').let { it.size == 5 && it[2] == "App" && it[4] == "ctrl" }

        fun isAnswerTopic(topic: String): Boolean = topic.split('/').let { it.size == 5 && it[2] == "device" && it[4] == "ctrl" }

        fun idOf(topic: String): String = topic.split('/')[3]

        /** `cd=1,...` (or the bare field list older firmware sends). */
        fun isStatus(text: String) = text.startsWith("cd=1,") || text.startsWith("tot_i=")

        /** The number after `cd=` at the start, e.g. 59 for `cd=59,led=0` and 1 for `cd=01`. */
        fun commandOf(text: String): Int? =
            Regex("""^cd=\s*(\d+)""").find(text.trim())?.groupValues?.get(1)?.toIntOrNull()

        /** Whether [text] answers a request with this `cd`. Some answers carry no `cd` at all. */
        fun answers(command: Int, text: String): Boolean = when {
            command == 1 -> isStatus(text)
            command == 10 -> text.startsWith("wifi_v=")
            else -> commandOf(text) == command || (commandOf(text) == null && text.startsWith("ret="))
        }
    }
}
