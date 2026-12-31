package dev.magnusv.venuslocal.server.hub.peer

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.time.Instant
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

class PeerJoinTest {
    private val now = Instant.parse("2026-12-31T10:00:00Z")
    private val data = Files.createTempDirectory("join")
    private val certs = Files.createTempDirectory("certs").also { dir ->
        listOf("server.p12", "mqtt-cert.pem", "mqtt-key.pem").forEach { dir.resolve(it).writeText("first $it") }
    }
    private val target = Files.createTempDirectory("second")
    private val env = mapOf("TZ" to "Europe/Berlin", "API_TOKEN" to "t=1", "NTFY_URL" to "", "DATABASE_PASSWORD" to "mine", "SERVER_IP" to "192.168.0.10")
    private val join = PeerJoin(data, certs, {}, { env }, { now })
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext(PeerJoin.PATH) { call ->
            val reply = join.serve(call.requestBody.readBytes())
            call.sendResponseHeaders(if (reply == null) 403 else 200, reply?.size?.toLong() ?: -1)
            reply?.let { call.responseBody.write(it) }
            call.close()
        }
    }.also { it.start() }
    private val url = "http://127.0.0.1:${server.address.port}"

    @After fun stop() = server.stop(0)

    private fun invite(expires: Instant = now.plusSeconds(900)) =
        data.resolve("peer-invite").writeText("CODE=$CODE\nEXPIRES=${expires.epochSecond}\nPEER_SECRET=0123456789abcdef\nSHARED_ADDRESS=192.168.0.250\n")

    @Test
    fun theSecondMachineGetsThePairsSettingsAndCertificatesOnce() {
        invite()
        val settings = PeerJoin.ask(url, CODE, "192.168.0.11", target)
        // Only what both need: not this machine's address or database, nor empty values, nor the code.
        assertEquals(
            mapOf("TZ" to "Europe/Berlin", "API_TOKEN" to "t=1", "PEER_SECRET" to "0123456789abcdef", "SHARED_ADDRESS" to "192.168.0.250"), settings,
        )
        assertEquals("first mqtt-key.pem", target.resolve("mqtt-key.pem").readText())
        assertEquals("192.168.0.11", data.resolve("peer-joined").readText().trim())
        assertFalse(data.resolve("peer-invite").exists())
        assertThrows(IllegalStateException::class.java) { PeerJoin.ask(url, CODE, "192.168.0.12", target) }
    }

    @Test
    fun aWrongCodeGetsNothingAndLeavesTheInvitationOpen() {
        invite()
        assertThrows(IllegalStateException::class.java) { PeerJoin.ask(url, "x".repeat(32), "192.168.0.11", target) }
        assertTrue(data.resolve("peer-invite").exists())
        assertFalse(data.resolve("peer-joined").exists())
    }

    @Test
    fun anOldInvitationIsClosed() {
        invite(expires = now)
        assertThrows(IllegalStateException::class.java) { PeerJoin.ask(url, CODE, "192.168.0.11", target) }
        assertFalse(data.resolve("peer-invite").exists())
    }

    private companion object {
        const val CODE = "00112233445566778899aabbccddeeff"
    }
}
