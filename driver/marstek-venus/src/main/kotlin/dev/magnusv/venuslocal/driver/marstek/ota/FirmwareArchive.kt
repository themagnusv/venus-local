package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.core.device.capability.FirmwareRelease
import dev.magnusv.venuslocal.core.device.capability.FirmwareVersion
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * The community firmware archive (github.com/sphings79/marstek-firmware-archiv): vendor images
 * collected with release notes and checksums (docs/ble-protocol.md §5.4). Only read when the user
 * looks for updates; the battery itself never talks to it.
 */
internal class FirmwareArchive(private val baseUrl: String = BASE_URL) {

    /** Control releases for [model], newest first; empty if the archive doesn't list the model. */
    suspend fun releases(model: VenusModel): List<FirmwareRelease> = parse(String(get("$baseUrl/index.json"), Charsets.UTF_8), model)

    /** Downloads [release]; throws [IOException] if it doesn't match the published size or checksum. */
    suspend fun download(release: FirmwareRelease): ByteArray {
        val bytes = get(release.url)
        if (release.size != null && bytes.size.toLong() != release.size) throw CorruptDownload("size ${bytes.size}, expected ${release.size}")
        if (release.sha256 != null && !sha256(bytes).equals(release.sha256, ignoreCase = true)) throw CorruptDownload("checksum differs")
        return bytes
    }

    class CorruptDownload(message: String) : IOException(message)

    fun parse(json: String, model: VenusModel): List<FirmwareRelease> {
        val code = CODES[model] ?: return emptyList()
        val index = JSON.decodeFromString(Index.serializer(), json)
        return index.devices[code]?.firmwares.orEmpty()
            .filter { it.type == "Control" }
            .mapNotNull { f ->
                val version = FirmwareVersion.parse(f.version) ?: return@mapNotNull null
                FirmwareRelease(
                    version = version,
                    beta = f.beta || version.beta,
                    date = f.date,
                    notes = f.noteEN?.trim()?.takeIf { it.isNotEmpty() },
                    url = "$baseUrl/" + f.file.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") },
                    size = f.size,
                    sha256 = f.sha256,
                )
            }
            .sortedByDescending { it.version }
    }

    private suspend fun get(url: String): ByteArray = withContext(Dispatchers.IO) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = TIMEOUT_MILLIS
            connection.useCaches = false
            connection.setRequestProperty("Cache-Control", "no-cache")
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("HTTP $status for $url")
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > FirmwareAnalysis.MAX_SIZE * 2) throw IOException("Response too large")
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }

    @Serializable
    private class Index(val devices: Map<String, Device> = emptyMap())

    @Serializable
    private class Device(val firmwares: List<Firmware> = emptyList())

    @Serializable
    private class Firmware(
        val type: String,
        val version: String,
        val beta: Boolean = false,
        val file: String,
        val size: Long? = null,
        val sha256: String? = null,
        val date: String? = null,
        val noteEN: String? = null,
    )

    companion object {
        const val BASE_URL = "https://raw.githubusercontent.com/sphings79/marstek-firmware-archiv/main"
        private const val TIMEOUT_MILLIS = 20_000
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Archive device codes; the Venus E v1/v2 has no Bluetooth update and isn't listed. */
        private val CODES = mapOf(
            VenusModel.VenusE3 to "VNSE3-0",
            VenusModel.VenusA to "VNSA-0",
            VenusModel.VenusD to "VNSD-0",
        )

        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
