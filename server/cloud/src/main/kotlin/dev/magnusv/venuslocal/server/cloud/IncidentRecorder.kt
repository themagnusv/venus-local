package dev.magnusv.venuslocal.server.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Notices when a battery falls over and keeps the evidence: the rolling debug log only covers a day,
 * so for each incident the hour before (and a few minutes after) is copied to `incidents/<time>/`
 * with a summary of what led up to it. It only reads the log; nothing is sent to the battery.
 *
 * An incident is the battery reconnecting to the broker while its old session is still open (a
 * restart or a network drop), or [SILENT_AFTER] status requests in a row going unanswered.
 */
class IncidentRecorder(
    private val dir: Path,
    private val console: (String) -> Unit,
    private val onIncident: (Incident) -> Unit = {},
    private val before: Duration = Duration.ofMinutes(60),
    private val after: Duration = Duration.ofMinutes(3),
    /** With a second server: whether the batteries are the ones going quiet here, or are on the other one. */
    private val role: PairRole = PairRole(),
) {
    data class Incident(val id: String, val at: Instant, val title: String, val summary: String, val folder: Path)

    private class Entry(val at: Instant, val line: String, val json: JsonObject)

    private val lines = ArrayDeque<Entry>()
    private var unansweredStreak = 0
    private var open: Pair<Instant, MutableList<String>>? = null
    private val scheduler = Executors.newSingleThreadScheduledExecutor { Thread(it, "incidents").apply { isDaemon = true } }

    /** Every line written to the debug log. */
    @Synchronized
    fun consume(line: String) {
        val json = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        val at = json.str("ts")?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: Instant.now()
        lines.addLast(Entry(at, line, json))
        while (lines.isNotEmpty() && lines.first().at.isBefore(at.minus(before).minus(after))) lines.removeFirst()
        when (json.str("kind")) {
            "mqtt-answered" -> unansweredStreak = 0
            "mqtt-unanswered" -> if (!role.lastHere) unansweredStreak = 0 else if (++unansweredStreak == SILENT_AFTER) trigger(at, "stopped answering ($SILENT_AFTER status requests in a row)")
            "mqtt-log" -> {
                val text = json.str("line").orEmpty()
                if ("already connected, closing old connection" in text && "Client mst_" in text) {
                    trigger(at, "reconnected to the broker while its old session was still open")
                }
            }
        }
    }

    private fun trigger(at: Instant, reason: String) {
        val current = open
        if (current != null) {
            current.second += reason
            return
        }
        open = at to mutableListOf(reason)
        console("incident: battery $reason; keeping the log around ${at}")
        scheduler.schedule({ runCatching { capture() }.onFailure { console("incident: saving failed: $it") } }, after.toMillis(), TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun capture() {
        val (at, reasons) = open ?: return
        open = null
        val window = lines.filter { !it.at.isBefore(at.minus(before)) }
        val id = at.toString().take(19).replace(':', '-')
        val folder = dir.resolve(id)
        Files.createDirectories(folder)
        Files.write(folder.resolve("log.jsonl"), window.map { it.line })
        val summary = summarize(window.map { it.json }, at, reasons)
        Files.writeString(folder.resolve("summary.md"), summary)
        val title = if (summary.contains(RESTARTED)) "Battery restarted" else "Battery stopped answering"
        console("incident: saved to $folder")
        // It went to the other server, which knows how it is.
        if (!role.lastHere) return console("incident: the battery is on the other server now; not reported")
        onIncident(Incident(id, at, title, summary, folder))
    }

    companion object {
        const val SILENT_AFTER = 4
        private const val RESTARTED = "**Restarted:** yes"
        private val STATUS_KEYS = listOf("grd_t", "wor_m", "cel_c", "bp", "grd_o", "grd_f", "bac_u", "err_t", "err_a", "wif_s", "ble")

        private fun JsonObject.str(key: String) = runCatching { this[key]?.jsonPrimitive?.content }.getOrNull()

        /** What happened around [at], in plain words, from the log lines of the window. */
        fun summarize(lines: List<JsonObject>, at: Instant, reasons: List<String>): String {
            fun ts(o: JsonObject) = o.str("ts")?.let { runCatching { Instant.parse(it) }.getOrNull() }
            fun short(o: JsonObject) = ts(o)?.toString()?.substring(11, 19) ?: "?"
            val isStatus = { o: JsonObject -> o.str("kind") == "mqtt-msg" && o.str("payload")?.startsWith("cd=1,") == true }
            val beforeIt = lines.filter { (ts(it) ?: at) <= at }
            val lastStatus = beforeIt.lastOrNull(isStatus)
            val lastAnswerAt = lastStatus?.let(::ts)
            val firstSilent = lines.firstOrNull { it.str("kind") == "mqtt-unanswered" && (lastAnswerAt == null || (ts(it) ?: at) > lastAnswerAt) }
            val startup = lines.filter {
                it.str("kind") == "time" && it.str("path")?.contains("getDateInfoeu") == true && (lastAnswerAt == null || (ts(it) ?: at) > lastAnswerAt)
            }
            val back = lines.firstOrNull { isStatus(it) && (ts(it) ?: at) > at }
            val runUpFrom = (lastAnswerAt ?: at).minus(Duration.ofMinutes(30))
            val runUp = lines.filter { (ts(it) ?: at) in runUpFrom..(firstSilent?.let(::ts) ?: at) }

            return buildString {
                appendLine("# Battery incident ${at.toString().take(19)}Z")
                appendLine()
                appendLine("**Why recorded:** ${reasons.distinct().joinToString("; ")}")
                appendLine("**Last answer:** ${lastAnswerAt?.toString()?.substring(11, 19) ?: "none in the window"}")
                appendLine("**First unanswered request:** ${firstSilent?.let(::short) ?: "none"}")
                appendLine(
                    if (startup.isNotEmpty()) "$RESTARTED (startup time request at ${startup.joinToString { short(it) }})"
                    else "**Restarted:** no startup time request seen: a network drop, not a restart",
                )
                appendLine("**Answering again:** ${back?.let(::short) ?: "not within the window"}")
                appendLine()
                lastStatus?.str("payload")?.let { payload ->
                    val fields = payload.split(',').associate { it.substringBefore('=') to it.substringAfter('=', "") }
                    appendLine("## Last status before")
                    appendLine(STATUS_KEYS.mapNotNull { k -> fields[k]?.let { "$k=$it" } }.joinToString(" "))
                    appendLine("UPS slot: ${fields["tim_9"] ?: "?"}")
                    appendLine()
                }
                appendLine("## The 30 minutes before (UTC)")
                val commands = runUp.filter {
                    it.str("kind") == "mqtt-msg" && it.str("topic")?.contains("/App/") == true && it.str("payload")?.trim() != "cd=01"
                }
                appendLine("- Commands to the battery over MQTT: ${if (commands.isEmpty()) "none" else ""}")
                commands.forEach { appendLine("  - ${short(it)} ${it.str("payload")}") }
                val answered = runUp.count { it.str("kind") == "mqtt-answered" }
                val unanswered = runUp.count { it.str("kind") == "mqtt-unanswered" }
                appendLine("- Hub's status requests: $answered answered, $unanswered unanswered")
                val http = runUp.filter { it.str("remote")?.let { r -> r != "127.0.0.1" && r != "broker" && r != "hub" } == true && it.str("path") != null && it.str("kind") != "reply" }
                appendLine("- HTTP calls from the battery: ${if (http.isEmpty()) "none" else ""}")
                http.forEach { appendLine("  - ${short(it)} ${it.str("kind")} ${it.str("path")?.substringBefore('?')}") }
                val udp = runUp.filter { it.str("kind")?.startsWith("udp-") == true }
                appendLine("- Local API (UDP) from the hub: ${udp.count { it.str("kind") == "udp-send" }} requests, ${udp.count { it.str("kind") == "udp-timeout" }} timeouts")
                val broker = lines.filter { it.str("kind") == "mqtt-log" && (ts(it) ?: at) >= runUpFrom }
                if (broker.isNotEmpty()) {
                    appendLine("- Broker log:")
                    broker.forEach { appendLine("  - ${it.str("line")}") }
                }
                appendLine()
                appendLine("Full log of the window: log.jsonl")
            }
        }
    }
}
