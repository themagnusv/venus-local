package dev.magnusv.venuslocal.server.cloud

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** Minimal HTTP/1.1 request, enough for the battery's few calls. */
data class HttpRequest(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray) {
    fun header(name: String) = headers[name.lowercase()]
}

/**
 * Reads requests off a keep-alive connection. Deliberately tiny: the server must control the
 * reply bytes exactly, which rules out a general-purpose HTTP stack.
 */
class HttpRequestReader(private val input: InputStream, private val maxBody: Int = 256 * 1024) {

    /** Next request, or null when the peer closed the connection. */
    fun next(): HttpRequest? {
        val head = readHead() ?: return null
        val lines = head.split("\r\n")
        val parts = lines.first().split(' ')
        require(parts.size >= 2) { "Bad request line: ${lines.first()}" }
        val headers = lines.drop(1).filter { ':' in it }.associate {
            it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim()
        }
        val body = when {
            headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> readChunked()
            else -> readFixed(headers["content-length"]?.toIntOrNull() ?: 0)
        }
        return HttpRequest(parts[0], parts[1], headers, body)
    }

    private fun readHead(): String? {
        val out = ByteArrayOutputStream()
        var match = 0
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else error("Connection closed mid-request")
            out.write(b)
            match = when {
                (match == 0 || match == 2) && b == '\r'.code -> match + 1
                (match == 1 || match == 3) && b == '\n'.code -> match + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (match == 4) return out.toString(Charsets.ISO_8859_1).removeSuffix("\r\n\r\n")
            check(out.size() <= MAX_HEAD) { "Request head too large" }
        }
    }

    private fun readFixed(length: Int): ByteArray {
        check(length <= maxBody) { "Body too large: $length" }
        return input.readNBytes(length)
    }

    private fun readChunked(): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val size = readLine().substringBefore(';').trim().toInt(16)
            if (size == 0) {
                while (readLine().isNotEmpty()) Unit // trailers
                return out.toByteArray()
            }
            check(out.size() + size <= maxBody) { "Body too large" }
            out.write(input.readNBytes(size))
            readLine()
        }
    }

    private fun readLine(): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) return out.toString(Charsets.ISO_8859_1).removeSuffix("\r")
            out.write(b)
        }
    }

    private companion object {
        const val MAX_HEAD = 16 * 1024
    }
}
