package dev.magnusv.venuslocal.server.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.PosixFilePermissions

/**
 * Configuration backups, one per device, kept verbatim.
 *
 * The vendor app uploads the battery's whole configuration (mode, schedule slots, limits, Wi-Fi
 * name and password) with `POST /external-services/api/v2/devices/backup-configs`. After a settings
 * change, firmware 148 fetches the latest backup and retries every ~12 s until it gets one; for a
 * device without a backup the vendor cloud answers with an empty body, and the battery keeps
 * retrying. Serving the stored backup ends that.
 *
 * Backups are never altered: the battery may apply what it receives, so a masked password would end
 * up on the device. They carry the Wi-Fi password, so files are owner-readable only and never logged.
 */
class BackupStore(private val dir: Path) {
    init {
        Files.createDirectories(dir)
    }

    fun save(devid: String, content: String) {
        require(DEVICE_ID.matches(devid)) { "Unexpected device id" }
        val temp = Files.createTempFile(dir, "backup", ".tmp", PosixFilePermissions.asFileAttribute(themagnusv_ONLY))
        Files.writeString(temp, content)
        Files.move(temp, file(devid), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun load(devid: String): String? =
        devid.takeIf(DEVICE_ID::matches)?.let(::file)?.takeIf(Files::exists)?.let(Files::readString)

    /**
     * Brings fields of the stored backup in line with the battery, leaving everything else (the
     * Wi-Fi credentials, fields of unknown meaning) as the vendor app wrote it. Null when there's no
     * backup for [devid] yet.
     */
    @Synchronized
    fun update(devid: String, fields: Map<String, String>, nowMillis: Long = System.currentTimeMillis()): Patched? {
        val current = load(devid) ?: return null
        val patched = patch(current, fields, nowMillis)
        if (patched.content != current) save(devid, patched.content)
        return patched
    }

    /** [changed] were different and are now updated; [missing] aren't in this backup and were left out. */
    data class Patched(val content: String, val changed: List<String>, val missing: List<String>)

    private fun file(devid: String) = dir.resolve("$devid.txt")

    companion object {
        val UPLOAD_PATH = Regex("^/external-services/api/v2/devices/backup-configs")
        val FETCH_PATH = Regex("^/external-services/api/v1/devices/backup-configs")
        private val DEVICE_ID = Regex("^[0-9A-Za-z]{8,64}$")
        private val themagnusv_ONLY = PosixFilePermissions.fromString("rw-------")

        /**
         * Fields the app may set, with the shape their value must have. Slots are `nm.<0-9>` with the
         * part after `nm=<n>,`. Everything else, the Wi-Fi name and password above all, is never written.
         */
        private val UPDATABLE: List<Pair<Regex, Regex>> = listOf(
            Regex("^wm$") to Regex("^\\d{1,2}$"),
            Regex("^dv$") to Regex("^\\d{1,3}$"),
            Regex("^ap$") to Regex("^[01]$"),
            Regex("^po$") to Regex("^\\d{1,5}$"),
            Regex("^nm\\.[0-9]$") to Regex("^bt=\\d{2}:\\d{2},et=\\d{2}:\\d{2},wk=\\d{1,3},vv=-?\\d{1,5},as=[01]$"),
        )

        /** Whether [key] may be set to [value]; anything else is refused as a whole. */
        fun accepts(key: String, value: String): Boolean = UPDATABLE.any { (k, v) -> k.matches(key) && v.matches(value) }

        /**
         * Replaces `key=value` segments (and `nm=<n>,…` slot segments) in a backup's `;`-separated
         * content, keeping order and every other segment byte for byte. `time` is set to [nowMillis]
         * when anything changed, as the vendor app does on each upload.
         */
        fun patch(content: String, fields: Map<String, String>, nowMillis: Long): Patched {
            require(fields.all { (k, v) -> accepts(k, v) }) { "Unsupported backup field or value" }
            val changed = mutableListOf<String>()
            val seen = mutableSetOf<String>()
            val segments = content.split(';').map { segment ->
                val key = segment.substringBefore('=')
                val name = if (key == "nm") "nm.${segment.substringAfter('=').substringBefore(',')}" else key
                val value = fields[name] ?: return@map segment
                seen += name
                val updated = if (key == "nm") "nm=${name.substringAfter('.')},$value" else "$key=$value"
                if (updated != segment) changed += name
                updated
            }
            val stamped = if (changed.isEmpty()) segments else segments.map { if (it.startsWith("time=")) "time=$nowMillis" else it }
            return Patched(stamped.joinToString(";"), changed, (fields.keys - seen).sorted())
        }

        /** `{"devid": …, "content": …}` from the vendor app's upload, or null if it isn't one. */
        fun parseUpload(body: ByteArray): Pair<String, String>? = runCatching {
            val json = Json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
            json.getValue("devid").jsonPrimitive.content to json.getValue("content").jsonPrimitive.content
        }.getOrNull()?.takeIf { (devid, content) -> DEVICE_ID.matches(devid) && content.isNotBlank() }

        /** The `devid` query parameter of the battery's fetch. */
        fun deviceOf(path: String): String? =
            path.substringAfter('?', "").split('&').firstOrNull { it.startsWith("devid=") }?.substringAfter('=')
    }
}
