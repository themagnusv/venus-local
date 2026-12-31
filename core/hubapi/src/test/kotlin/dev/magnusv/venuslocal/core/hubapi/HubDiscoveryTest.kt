package dev.magnusv.venuslocal.core.hubapi

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class HubDiscoveryTest {
    private fun server(health: String, devices: String? = null): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        mapOf("/api/v1/health" to health, "/api/v1/devices" to devices).forEach { (path, body) ->
            if (body != null) createContext(path) { ex ->
                val bytes = body.toByteArray()
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
        }
        start()
    }

    @Test
    fun `finds hubs and ignores other services with a health endpoint`() = runBlocking {
        val hub = server("""{"ok":true,"zone":"Europe/Kyiv","service":"venus-local"}""")
        val other = server("""{"ok":true,"zone":"UTC"}""")
        try {
            val ports = listOf(hub.address.port, other.address.port)
            val found = HubDiscovery(ports, hint = { null }).search(listOf("127.0.0.1")).toList()
            assertEquals(listOf(FoundHub("127.0.0.1:${hub.address.port}", "Europe/Kyiv")), found)
        } finally {
            hub.stop(0)
            other.stop(0)
        }
    }

    @Test
    fun `recognises hubs that predate the service field by their device list`() = runBlocking {
        val older = server("""{"ok":true,"zone":"Europe/Kyiv"}""", devices = """[{"id":"0a1b2c3de4f5","name":"Venus E 3.0 e4f5","model":"Venus E 3.0"}]""")
        val other = server("""{"ok":true,"zone":"UTC"}""", devices = """{"items":[]}""")
        try {
            val ports = listOf(older.address.port, other.address.port)
            val found = HubDiscovery(ports, hint = { null }).search(listOf("127.0.0.1")).toList()
            assertEquals(listOf(FoundHub("127.0.0.1:${older.address.port}", "Europe/Kyiv")), found)
        } finally {
            older.stop(0)
            other.stop(0)
        }
    }

    private fun hub(host: Int, peer: Int? = null) = FoundHub("192.168.0.$host:8080", "z", peer?.let { "192.168.0.$it:8080" })

    @Test
    fun `a pair shows as its shared address, whichever server holds it`() {
        for (behind in listOf(10 to 11, 11 to 10)) {
            val shared = hub(12, peer = behind.second)
            val all = listOf(hub(10, peer = 11), hub(11, peer = 10), shared, hub(50))
            for (order in listOf(all, all.reversed())) assertEquals(setOf(shared, hub(50)), order.withPairsAsOne(done = true).toSet())
        }
    }

    @Test
    fun `without a shared address or with one server off everything found stays`() {
        val apart = listOf(hub(10, peer = 11), hub(11, peer = 10))
        assertEquals(apart, apart.withPairsAsOne(done = true))
        val oneOff = listOf(hub(12, peer = 11), hub(10, peer = 11))
        assertEquals(oneOff, oneOff.withPairsAsOne(done = true))
        assertEquals(oneOff.take(1), oneOff.withPairsAsOne(done = false))
        assertEquals(listOf(hub(10), hub(50)), listOf(hub(10), hub(50)).withPairsAsOne(done = false))
    }

    @Test
    fun `asks the stand-in cloud's address first`() = runBlocking {
        val asked = mutableListOf<String>()
        HubDiscovery(listOf(8080), parallel = 1, hint = { "192.168.0.132" }, probe = { host, _ -> asked += host; null })
            .search(listOf("192.168.0.10", "192.168.0.132")).toList()
        assertEquals(listOf("192.168.0.132", "192.168.0.10"), asked)
    }

    @Test
    fun `subnet hosts stay within a 24-bit network around the phone`() {
        val hosts = HubDiscovery.subnetHosts("192.168.0.101", 16)
        assertEquals(253, hosts.size)
        assertTrue("192.168.0.1" in hosts && "192.168.0.254" in hosts && "192.168.0.101" !in hosts)
    }
}
