package dev.magnusv.venuslocal.core.hubapi

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.time.LocalDate

class HubClientTest {
    private lateinit var server: HttpServer
    private var lastAuth: String? = null
    private var lastQuery: String? = null
    private var serverInfo = ""

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/") { ex ->
            lastAuth = ex.requestHeaders.getFirst("Authorization")
            lastQuery = ex.requestURI.query
            val (code, body) = when {
                ex.requestURI.path.endsWith("/energy") ->
                    200 to """{"period":"day","from":"a","to":"b","gridInWh":500,"deliveredWh":40,"buckets":[{"start":"s","gridInWh":500,"gridOutWh":0,"backupWh":40}],"extra":1}"""
                ex.requestURI.path.endsWith("/devices") -> 401 to """{"error":"missing or wrong token"}"""
                else -> 200 to """{"ok":true,"zone":"Europe/Kyiv"}"""
            }
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/v2/server") { ex ->
            val bytes = serverInfo.toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @After
    fun stop() = server.stop(0)

    private val address get() = "127.0.0.1:${server.address.port}/"

    @Test
    fun readsEnergyAndSendsTheToken() = runBlocking {
        val energy = HubClient(address, token = "t").energy("0a1b2c3de4f5", StatsPeriod.Month, LocalDate.of(2026, 11, 14))
        assertEquals(500, energy.gridInWh)
        assertEquals(40, energy.buckets.single().backupWh)
        assertEquals("Bearer t", lastAuth)
        assertEquals("period=month&date=2026-11-14", lastQuery)
    }

    @Test
    fun readsTheSecondServerAndDoesWithoutOne() = runBlocking {
        fun info(peer: String) =
            """{"version":"v","startedAt":"s","zone":"z","cloud":true,"broker":true,"historyStore":"SQLite","availability":{"recordedSince":"r","last7Days":1.0,"last30Days":1.0,"outages":[]}$peer}"""
        serverInfo = info(""","peer":{"url":"http://192.168.0.11:8080","batteriesHere":false,"reachable":true}""")
        val peer = HubClient(address).server().peer!!
        assertEquals("http://192.168.0.11:8080", peer.url)
        assertEquals(false, peer.batteriesHere)
        serverInfo = info("")
        assertEquals(null, HubClient(address).server().peer)
    }

    @Test
    fun normalizesTheAddress() {
        assertEquals("http://192.168.0.132:8080", HubClient(" 192.168.0.132:8080/ ").baseUrl)
        assertEquals("https://hub.lan", HubClient("https://hub.lan").baseUrl)
    }

    @Test
    fun reportsTheServersError() = runBlocking {
        try {
            HubClient(address).devices()
            fail("expected an error")
        } catch (e: HubException) {
            assertEquals(401, e.status)
            assertEquals("missing or wrong token", e.message)
        }
    }

    @Test
    fun unreachableHubIsAHubException() = runBlocking {
        try {
            HubClient("127.0.0.1:1").health()
            fail("expected an error")
        } catch (e: HubException) {
            assertEquals(null, e.status)
        }
    }
}
