package dev.magnusv.venuslocal.server.hub.status

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A file to attach to a bug report: what the server knows, with what identifies a household masked.
 * Addresses, MACs and device ids, the vendor-cloud id, MQTT topic ids and Wi-Fi network names become
 * `ip-1`, `mac-1`, `cloud-1`, `topic-1`, `wifi-1`, the same placeholder for the same value in every
 * file, so the files still line up. Secrets never get in: tokens and passwords are left out of the
 * settings, and the logs already mask account data when they're written.
 */
class SupportPackage(
    /**
     * Values the server knows, masked wherever they appear, by placeholder kind: `wifi` network names,
     * `topic` ids, `cloud` ids. The patterns below only catch them in their usual places.
     */
    known: Map<String, Collection<String>> = emptyMap(),
) {
    private val placeholders = linkedMapOf<String, String>()
    private val counters = mutableMapOf<String, Int>()
    private val files = linkedMapOf<String, String>()
    private val literal = known.flatMap { (kind, values) -> values.filter { it.length >= 3 }.map { kind to it } }
        .sortedByDescending { it.second.length }

    /** Adds a file; its text is masked. */
    fun add(name: String, text: String) {
        files[name] = mask(text)
    }

    /** The zip. */
    fun build(): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Synchronized
    fun mask(text: String): String {
        var masked = text
        literal.forEach { (kind, value) -> masked = masked.replace(value, placeholder(kind, normalized(kind, value))) }
        PATTERNS.forEach { (kind, regex) ->
            masked = regex.replace(masked) { m -> if (m.value in KEEP) m.value else placeholder(kind, normalized(kind, m.value)) }
        }
        return masked
    }

    /** One battery, one placeholder: `0A:1B:2C:3D:E4:F5` and `0a1b2c3de4f5` are the same MAC. */
    private fun normalized(kind: String, value: String) =
        if (kind == "mac") value.replace(":", "").replace("-", "").lowercase() else value.lowercase()

    private fun placeholder(kind: String, value: String): String = placeholders.getOrPut("$kind:$value") {
        val n = (counters[kind] ?: 0) + 1
        counters[kind] = n
        "$kind-$n"
    }

    companion object {
        /** Order matters: longer ids first, so a MAC inside a topic isn't masked twice. */
        private val PATTERNS = listOf(
            // MQTT topic ids of the batteries (marstek_energy/VNSE3-0/App/<id>/ctrl).
            "topic" to Regex("""(?<=/(?:App|device)/)[A-Za-z0-9]{16,40}(?=/)"""),
            // The battery's id at the vendor cloud (uid=123456789012345678901234).
            "cloud" to Regex("""\b\d{20,30}\b"""),
            "mac" to Regex("""\b(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}\b"""),
            // Device ids: the Bluetooth MAC without separators.
            "mac" to Regex("""\b[0-9a-f]{12}\b"""),
            "ip" to Regex("""\b(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}\b"""),
        )

        /** Addresses that say nothing about a household. */
        private val KEEP = setOf("127.0.0.1", "0.0.0.0", "255.255.255.255")
    }
}
