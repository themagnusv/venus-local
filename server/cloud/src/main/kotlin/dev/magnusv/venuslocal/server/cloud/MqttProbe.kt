package dev.magnusv.venuslocal.server.cloud

import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Logs MQTT connection attempts on [server], with the host name the battery asked for in its TLS
 * ClientHello, and drops them. For setups without the stand-in broker (compose runs mosquitto on 8883
 * and sets MQTT_PORT=0).
 */
class MqttProbe(private val server: ServerSocket, private val log: TelemetryLog, private val console: (String) -> Unit = ::println) {

    fun start() = thread(name = "mqtt-probe", isDaemon = true) {
        console("mqtt probe listening on :${server.localPort} (log only)")
        while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: continue
            thread(isDaemon = true) {
                socket.use {
                    it.soTimeout = 2_000
                    val buffer = ByteArray(512)
                    val read = runCatching { it.getInputStream().read(buffer) }.getOrDefault(0).coerceAtLeast(0)
                    val sni = sniOf(buffer.copyOf(read))
                    val remote = it.inetAddress.hostAddress
                    log.record("mqtt", remote, null, mapOf("sni" to (sni ?: ""), "bytes" to read.toString()))
                    console("mqtt   CONNECT from $remote${sni?.let { s -> " (sni $s)" } ?: ""}")
                }
            }
        }
    }

    companion object {
        /** Server name from a TLS ClientHello, or null if the bytes aren't one. */
        fun sniOf(b: ByteArray): String? = runCatching {
            if (b.size < 45 || b[0].toInt() != 0x16 || b[5].toInt() != 0x01) return null
            fun u8(i: Int) = b[i].toInt() and 0xFF
            fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
            var p = 5 + 4 + 2 + 32
            p += 1 + u8(p)
            p += 2 + u16(p)
            p += 1 + u8(p)
            val end = p + 2 + u16(p)
            p += 2
            while (p + 4 <= minOf(end, b.size)) {
                val type = u16(p)
                val len = u16(p + 2)
                if (type == 0) {
                    val nameLen = u16(p + 7)
                    return String(b, p + 9, nameLen, Charsets.US_ASCII)
                }
                p += 4 + len
            }
            null
        }.getOrNull()
    }
}
