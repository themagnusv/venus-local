package dev.magnusv.venuslocal.server.cloud

import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.Path
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Endpoints whose real reply can be captured once from the vendor cloud and replayed locally.
 *
 * Some calls need actual data back (not just `"code":0`), and that data isn't documented. Rather
 * than inventing device configuration, the genuine reply is fetched once (opt-in, per endpoint)
 * and replayed byte for byte afterwards. Telemetry is deliberately not capturable: it carries
 * measurements, and only a success marker is needed for it.
 */
enum class Capturable(val key: String, val path: Regex) {
    BackupConfigs("backup-configs", Regex("^/external-services/api/v1/devices/backup-configs")),
    ;

    companion object {
        fun parse(keys: String?): Set<Capturable> =
            keys.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty).mapNotNull { k ->
                entries.firstOrNull { it.key == k } ?: run { System.err.println("Unknown CAPTURE key ignored: $k"); null }
            }.toSet()
    }
}

/** Stored genuine replies, one file per endpoint. */
class CaptureStore(private val dir: Path) {
    init {
        Files.createDirectories(dir)
    }

    private fun file(endpoint: Capturable) = dir.resolve("${endpoint.key}.http")

    fun load(endpoint: Capturable): ByteArray? = file(endpoint).takeIf(Files::exists)?.let(Files::readAllBytes)

    fun save(endpoint: Capturable, raw: ByteArray) {
        Files.write(file(endpoint), raw)
    }

    companion object {
        private val httpDate = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)

        /** The stored reply with only its Date header brought up to date; everything else verbatim. */
        fun replay(raw: ByteArray, nowUtc: ZonedDateTime): ByteArray {
            val text = String(raw, Charsets.ISO_8859_1)
            val headEnd = text.indexOf("\r\n\r\n").takeIf { it > 0 } ?: return raw
            val head = text.substring(0, headEnd).replace(Regex("(?im)^Date: .*$"), "Date: ${httpDate.format(nowUtc)}")
            return (head + text.substring(headEnd)).toByteArray(Charsets.ISO_8859_1)
        }
    }
}

/**
 * Forwards one request to the real cloud over plain HTTP and returns the raw reply bytes,
 * untouched. Addressed by IP: this server is what the vendor host names resolve to on the LAN.
 */
class UpstreamFetcher(private val ip: String, private val port: Int = 80, private val timeoutMillis: Int = 8_000) {

    fun fetch(request: HttpRequest): ByteArray? = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(ip, port), timeoutMillis)
            socket.soTimeout = timeoutMillis
            val head = buildString {
                append("${request.method} ${request.path} HTTP/1.1\r\n")
                append("Host: ${request.header("host") ?: "eu.hamedata.com"}\r\n")
                request.headers.filterKeys { it !in HOP_BY_HOP }.forEach { (k, v) -> append("$k: $v\r\n") }
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply { write(head.toByteArray(Charsets.ISO_8859_1)); write(request.body); flush() }
            readResponse(socket)
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun readResponse(socket: Socket): ByteArray {
        val input = socket.getInputStream()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val n = try { input.read(buffer) } catch (_: SocketTimeoutException) { -1 }
            if (n < 0) break
            out.write(buffer, 0, n)
            if (isComplete(out.toByteArray())) break
            check(out.size() < MAX_REPLY) { "Upstream reply too large" }
        }
        return out.toByteArray()
    }

    companion object {
        /** HTTP status code of a raw reply, or null if it doesn't start with a status line. */
        fun status(raw: ByteArray): Int? =
            Regex("^HTTP/\\d(?:\\.\\d)? (\\d{3})").find(String(raw, 0, minOf(raw.size, 32), Charsets.ISO_8859_1))
                ?.groupValues?.get(1)?.toInt()

        private const val MAX_REPLY = 256 * 1024
        private val HOP_BY_HOP = setOf("host", "connection", "keep-alive", "transfer-encoding", "content-length")

        private fun isComplete(bytes: ByteArray): Boolean {
            val text = String(bytes, Charsets.ISO_8859_1)
            val headEnd = text.indexOf("\r\n\r\n").takeIf { it >= 0 } ?: return false
            val head = text.substring(0, headEnd).lowercase()
            val body = text.substring(headEnd + 4)
            return when {
                "transfer-encoding: chunked" in head -> body.endsWith("0\r\n\r\n")
                else -> Regex("content-length:\\s*(\\d+)").find(head)?.let { body.length >= it.groupValues[1].toInt() } ?: false
            }
        }
    }
}
