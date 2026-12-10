package dev.magnusv.venuslocal.transport.udp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.JsonObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException

/**
 * Sends one datagram to many hosts from a single socket and collects every answer.
 *
 * Used for discovery: broadcast alone is unreliable on some firmware, while unicast to every host
 * of a /24 takes well under a second.
 */
object UdpSweep {
    data class Reply(val host: String, val body: JsonObject)

    fun sweep(
        hosts: List<String>,
        port: Int,
        payload: String,
        listenMillis: Long = 2_500,
        rounds: Int = 2,
    ): Flow<Reply> = flow {
        val seen = mutableSetOf<String>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            val bytes = payload.toByteArray()
            repeat(rounds) { round ->
                currentCoroutineContext().ensureActive()
                // One line per round rather than per host: a /24 sweep is 255 datagrams.
                UdpTraffic.emit("sweep", hosts.firstOrNull() ?: "", port, "hosts" to hosts.size, "round" to round + 1, "payload" to payload)
                for (host in hosts) {
                    if (host in seen) continue
                    runCatching { socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName(host), port)) }
                }
                val deadline = System.currentTimeMillis() + listenMillis
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) break
                    // Short waits, so the sweep stops soon after its collector has what it needs.
                    currentCoroutineContext().ensureActive()
                    socket.soTimeout = remaining.coerceAtMost(UdpJsonRpcClient.RECEIVE_SLICE_MILLIS).toInt()
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    val from = packet.address.hostAddress ?: continue
                    val text = packet.data.decodeToString(0, packet.length)
                    UdpTraffic.emit("sweep-reply", from, packet.port, "payload" to text)
                    if (!seen.add(from)) continue
                    val body = UdpJsonRpcClient.parse(text) ?: continue
                    emit(Reply(from, body))
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Every host address of the network [ip] is in, plus the broadcast address. Networks larger than
     * /24 are narrowed to the phone's own /24 to keep the sweep fast.
     */
    fun hostsOf(ip: String, prefixLength: Int): List<String> {
        val parts = ip.split('.').map { it.toInt() }
        require(parts.size == 4) { "Not an IPv4 address: $ip" }
        val address = parts.fold(0L) { acc, p -> (acc shl 8) or p.toLong() }
        val prefix = prefixLength.coerceIn(24, 30)
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val network = address and mask
        val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
        val hosts = (network + 1 until broadcast).filter { it != address }.map(::format)
        return hosts + format(broadcast)
    }

    private fun format(v: Long) = "${v shr 24 and 0xFF}.${v shr 16 and 0xFF}.${v shr 8 and 0xFF}.${v and 0xFF}"
}
