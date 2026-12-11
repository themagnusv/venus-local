package dev.magnusv.venuslocal.transport.udp

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * JSON-RPC over UDP, one request in flight at a time.
 *
 * Embedded devices tend to drop datagrams that arrive in quick succession, so requests are
 * serialised, spaced by [minGapMillis], and retried on timeout. Replies are matched by `id`; stray
 * datagrams (late replies to an earlier attempt) are ignored.
 */
class UdpJsonRpcClient(
    private val host: String,
    private val port: Int,
    private val timeoutMillis: Int = 1_500,
    private val attempts: Int = 3,
    private val minGapMillis: Long = 250,
) {
    private val mutex = Mutex()
    private val nextId = AtomicInteger(1)
    private var lastRequestAt = 0L

    suspend fun call(method: String, params: JsonObject = DEFAULT_PARAMS): JsonObject = mutex.withLock {
        var lastError: Exception? = null
        repeat(attempts) { attempt ->
            pace()
            try {
                return@withLock exchange(method, params, attempt + 1)
            } catch (e: SocketTimeoutException) {
                UdpTraffic.emit("timeout", host, port, "method" to method, "attempt" to attempt + 1, "waitedMs" to timeoutMillis)
                lastError = e
            }
        }
        throw RpcTimeoutException(method, lastError)
    }

    private suspend fun pace() {
        val wait = lastRequestAt + minGapMillis - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        lastRequestAt = System.currentTimeMillis()
    }

    private suspend fun exchange(method: String, params: JsonObject, attempt: Int): JsonObject = withContext(Dispatchers.IO) {
        val id = nextId.getAndIncrement()
        val request = buildJsonObject {
            put("id", id)
            put("method", method)
            put("params", params)
        }
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMillis
            val bytes = request.toString().toByteArray()
            val sentAt = System.currentTimeMillis()
            UdpTraffic.emit("send", host, port, "method" to method, "id" to id, "attempt" to attempt, "payload" to request)
            socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName(host), port))

            val deadline = System.currentTimeMillis() + timeoutMillis
            val buffer = ByteArray(MAX_DATAGRAM)
            while (true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) throw SocketTimeoutException()
                // Short waits, so a cancelled caller (e.g. the battery moved) isn't held up.
                ensureActive()
                socket.soTimeout = remaining.coerceAtMost(RECEIVE_SLICE_MILLIS).toInt()
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val text = packet.data.decodeToString(0, packet.length)
                val reply = parse(text)
                val matches = reply?.get("id")?.jsonPrimitive?.intOrNull == id
                UdpTraffic.emit(
                    if (matches) "reply" else "stray", packet.address.hostAddress, packet.port,
                    "method" to method, "id" to id, "ms" to System.currentTimeMillis() - sentAt, "payload" to text,
                )
                if (reply == null || !matches) continue
                return@withContext unwrap(method, reply)
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }
    }

    companion object {
        val DEFAULT_PARAMS = buildJsonObject { put("id", 0) }
        private const val MAX_DATAGRAM = 8 * 1024
        internal const val RECEIVE_SLICE_MILLIS = 200L
        internal val json = Json { ignoreUnknownKeys = true }

        internal fun parse(text: String): JsonObject? =
            runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()

        internal fun unwrap(method: String, reply: JsonObject): JsonObject {
            reply["error"]?.let { throw RpcErrorException(method, it.errorCode(), it.toString()) }
            return reply["result"]?.jsonObject ?: throw RpcErrorException(method, null, "No result")
        }

        private fun JsonElement.errorCode(): Int? =
            runCatching { jsonObject["code"]?.jsonPrimitive?.int }.getOrNull()
    }
}

open class RpcException(message: String, cause: Throwable? = null) : Exception(message, cause)

class RpcTimeoutException(method: String, cause: Throwable?) : RpcException("$method timed out", cause)

class RpcErrorException(method: String, val code: Int?, detail: String) : RpcException("$method failed: $detail")
