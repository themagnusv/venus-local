package dev.magnusv.venuslocal.transport.udp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import kotlin.concurrent.thread

class UdpJsonRpcClientTest {
    /** Fake device: ignores the first [dropFirst] requests, then answers with the request id. */
    private fun fakeDevice(dropFirst: Int, reply: (id: Int) -> String): DatagramSocket {
        val socket = DatagramSocket(0)
        thread(isDaemon = true) {
            var seen = 0
            val buf = ByteArray(4096)
            while (!socket.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                runCatching { socket.receive(p) }.onFailure { return@thread }
                val req = UdpJsonRpcClient.parse(p.data.decodeToString(0, p.length))!!
                if (seen++ < dropFirst) continue
                val id = req["id"]!!.jsonPrimitive.int
                // A stale datagram first, which the client must skip.
                val stale = """{"id":${id - 1},"result":{"x":0}}""".toByteArray()
                socket.send(DatagramPacket(stale, stale.size, p.socketAddress))
                val out = reply(id).toByteArray()
                socket.send(DatagramPacket(out, out.size, p.socketAddress))
            }
        }
        return socket
    }

    @Test
    fun `retries dropped requests and matches by id`() = runBlocking {
        fakeDevice(dropFirst = 1) { id -> """{"id":$id,"result":{"soc":47}}""" }.use { device ->
            val client = UdpJsonRpcClient("127.0.0.1", device.localPort, timeoutMillis = 300, minGapMillis = 0)
            val result = client.call("ES.GetStatus")
            assertEquals(47, result["soc"]!!.jsonPrimitive.int)
        }
    }

    @Test
    fun `device error becomes RpcErrorException`() {
        fakeDevice(dropFirst = 0) { id -> """{"id":$id,"error":{"code":-32601,"message":"Method not found"}}""" }.use { device ->
            val client = UdpJsonRpcClient("127.0.0.1", device.localPort, timeoutMillis = 300, minGapMillis = 0)
            val e = assertThrows(RpcErrorException::class.java) { runBlocking { client.call("Nope") } }
            assertEquals(-32601, e.code)
        }
    }

    @Test
    fun `gives up after all attempts`() {
        fakeDevice(dropFirst = 99) { "" }.use { device ->
            val client = UdpJsonRpcClient("127.0.0.1", device.localPort, timeoutMillis = 100, attempts = 2, minGapMillis = 0)
            assertThrows(RpcTimeoutException::class.java) { runBlocking { client.call("X") } }
        }
    }
}
