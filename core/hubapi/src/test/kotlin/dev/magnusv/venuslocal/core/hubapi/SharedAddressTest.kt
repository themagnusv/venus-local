package dev.magnusv.venuslocal.core.hubapi

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetSocketAddress

class SharedAddressTest {
    private class Memory(address: String) : HubConnection {
        override val settings = MutableStateFlow<HubSettings?>(HubSettings(address, "t"))
        override suspend fun save(settings: HubSettings?) { this.settings.value = settings }
    }

    /** One server on every loopback address, so 127.0.0.2 can be the shared one. */
    private var shared: String? = "127.0.0.2"
    private val server = HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0).apply {
        createContext("/api/v2/server") { ex ->
            val field = shared?.let { ""","sharedAddress":"$it"""" }.orEmpty()
            val body = """{"version":"v","startedAt":"s","zone":"UTC","cloud":true,"broker":true,"historyStore":"SQLite","availability":{"recordedSince":"s","last7Days":1,"last30Days":1,"outages":[]}$field}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        start()
    }
    private val port = server.address.port

    @After fun stop() = server.stop(0)

    private fun after(address: String) = runBlocking { Memory(address).also { it.useSharedAddress() }.settings.value }

    @Test
    fun theAppMovesToTheSharedAddressWithItsPassword() = assertEquals(HubSettings("127.0.0.2:$port", "t"), after("127.0.0.1:$port"))

    @Test
    fun oneServerAndAChosenNameStay() {
        assertEquals("localhost:$port", after("localhost:$port")?.address)
        shared = null
        assertEquals("127.0.0.1:$port", after("127.0.0.1:$port")?.address)
    }

    @Test
    fun anAddressThatDoesntAnswerIsntUsed() {
        shared = "127.0.0.300"
        assertEquals("127.0.0.1:$port", after("127.0.0.1:$port")?.address)
    }
}
