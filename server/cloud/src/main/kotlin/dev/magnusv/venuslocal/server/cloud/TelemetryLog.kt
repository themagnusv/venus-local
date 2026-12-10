package dev.magnusv.venuslocal.server.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.time.Instant

/**
 * Append-only JSONL of everything the battery exchanges with the stand-in cloud: HTTP calls, MQTT
 * messages and the broker's own log. One file per hour; files older than [keepHours] are deleted,
 * oldest first, so the log is a rolling window for debugging. Nothing leaves the LAN. [keepHours] is
 * asked at each prune, so a value changed in the web page takes effect without a restart.
 */
class TelemetryLog(private val dir: Path, private val keepHours: () -> Long = { 24 }) {
    /** Sees every line as it's written (the [IncidentRecorder]); must be quick. */
    @Volatile
    var observer: ((String) -> Unit)? = null

    /** What the batteries did last, for the setup check. */
    val activity = CloudActivity()

    init {
        Files.createDirectories(dir)
    }

    /** Deletes the files that ended before the window. */
    @Synchronized
    fun prune(now: Instant = Instant.now()) {
        val cutoff = now.minus(java.time.Duration.ofHours(keepHours()))
        Files.list(dir).use { files ->
            files.filter { it.fileName.toString().let { n -> n.startsWith("cloud-") && n.endsWith(".jsonl") } }
                .filter { fileEnd(it.fileName.toString())?.isBefore(cutoff) == true }
                .forEach { runCatching { Files.delete(it) } }
        }
    }

    /**
     * Refills [activity] from the log files of the last [window], so after a restart the setup check
     * knows what the batteries did before it instead of waiting for their next calls.
     */
    fun replayActivity(window: java.time.Duration = java.time.Duration.ofHours(2), now: Instant = Instant.now()) {
        val since = now.minus(window)
        val files = Files.list(dir).use { list ->
            list.filter { it.fileName.toString().let { n -> n.startsWith("cloud-") && n.endsWith(".jsonl") } }
                .filter { fileEnd(it.fileName.toString())?.isAfter(since) == true }
                .sorted()
                .toList()
        }
        files.forEach { file ->
            Files.readAllLines(file).forEach { line ->
                runCatching {
                    val o = Json.parseToJsonElement(line).jsonObject
                    val kind = o["kind"]!!.jsonPrimitive.content
                    if (kind !in CloudActivity.KINDS && kind != "mqtt-log") return@runCatching
                    val at = Instant.parse(o["ts"]!!.jsonPrimitive.content)
                    if (at.isBefore(since)) return@runCatching
                    val extra = o["line"]?.jsonPrimitive?.content?.let { mapOf("line" to it) }.orEmpty()
                    activity.note(kind, o["remote"]!!.jsonPrimitive.content, o["path"]?.jsonPrimitive?.content, extra, at)
                }
            }
        }
    }

    @Synchronized
    fun record(kind: String, remote: String, request: HttpRequest?, extra: Map<String, String> = emptyMap()) {
        val now = Instant.now()
        val line = buildJsonObject {
            put("ts", now.toString())
            put("kind", kind)
            put("remote", remote)
            request?.let {
                put("method", it.method)
                put("path", redact(it.path))
                put("host", it.header("host"))
                put("body", bodyJson(it.body))
            }
            extra.forEach { (k, v) -> put(k, v) }
        }.toString()
        Files.writeString(dir.resolve("cloud-${now.toString().take(13)}.jsonl"), line + "\n", CREATE, APPEND)
        activity.note(kind, remote, request?.path, extra, now)
        observer?.let { runCatching { it(line) } }
    }

    private fun bodyJson(body: ByteArray): JsonElement {
        val text = redactBody(body.toString(Charsets.UTF_8))
        return runCatching { Json.parseToJsonElement(text) }.getOrElse { JsonPrimitive(text) }
    }

    companion object {
        private val SENSITIVE = setOf("token", "mailbox", "email", "password", "pwd")

        private val WIFI_PASSWORD = Regex("""\bwp=[^;"]*""")

        /**
         * Masks what identifies the user: sensitive query parameters (account email, session tokens)
         * and path segments that are emails (the vendor app puts the account email in some paths).
         */
        fun redact(path: String): String {
            val base = path.substringBefore('?').split('/').joinToString("/") { if ('@' in it) "REDACTED" else it }
            val query = path.substringAfter('?', "")
            if (query.isEmpty()) return base
            val cleaned = query.split('&').joinToString("&") { pair ->
                val key = pair.substringBefore('=')
                if (key.lowercase() in SENSITIVE) "$key=REDACTED" else pair
            }
            return "$base?$cleaned"
        }

        /** The vendor app's configuration backups carry the Wi-Fi password as `wp=…;`. */
        fun redactBody(text: String): String = WIFI_PASSWORD.replace(text, "wp=REDACTED")

        /** When the period a file covers ends: `cloud-2026-11-21T15.jsonl` (an hour) or `cloud-2026-11-21.jsonl` (a day). */
        internal fun fileEnd(name: String): Instant? {
            val stamp = name.removePrefix("cloud-").removeSuffix(".jsonl")
            return runCatching {
                if (stamp.length == 13) Instant.parse("$stamp:00:00Z").plusSeconds(3600)
                else java.time.LocalDate.parse(stamp).plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
            }.getOrNull()
        }
    }
}
