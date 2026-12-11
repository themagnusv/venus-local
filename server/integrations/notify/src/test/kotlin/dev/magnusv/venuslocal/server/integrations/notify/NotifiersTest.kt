package dev.magnusv.venuslocal.server.integrations.notify

import com.sun.net.httpserver.HttpServer
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Battery
import dev.magnusv.venuslocal.server.integration.Hub
import dev.magnusv.venuslocal.server.integration.Severity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

class NotifiersTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val received = CopyOnWriteArrayList<Pair<Map<String, String>, String>>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            paths += exchange.requestURI.path
            val headers = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
            received += headers to exchange.requestBody.readBytes().decodeToString()
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val url = "$base/topic"
    private val paths = CopyOnWriteArrayList<String>()

    private val alerts = MutableSharedFlow<Alert>(extraBufferCapacity = 8)
    private val hub = object : Hub {
        override val batteries = MutableStateFlow(emptyMap<String, Battery>())
        override val alerts = this@NotifiersTest.alerts
        override val zone: ZoneId = ZoneId.of("Europe/Kyiv")
        override fun log(line: String) = Unit
    }
    private val alert = Alert("0a1b2c3de4f5", "Battery", AlertKind.Offline, Severity.Warning, "Battery offline", "No answer for 10 min", Instant.parse("2026-11-29T12:00:00Z"))

    @After fun close() {
        scope.cancel()
        server.stop(0)
    }

    private fun deliver() = runBlocking {
        delay(100) // the integration subscribes
        alerts.emit(alert)
        withTimeout(5_000) { while (received.isEmpty()) delay(20) }
        received.single()
    }

    @Test fun `ntfy gets the alert with its title, priority and token`() {
        NtfyFactory().create { mapOf("NTFY_URL" to url, "NTFY_TOKEN" to "tk")[it] }!!.start(hub, scope)
        val (headers, body) = deliver()
        assertEquals("Battery offline", headers["title"])
        assertEquals("high", headers["priority"])
        assertEquals("Bearer tk", headers["authorization"])
        assertEquals("No answer for 10 min", body)
    }

    @Test fun `the Home Assistant webhook gets the alert as JSON`() {
        HomeAssistantWebhookFactory().create { if (it == "HA_WEBHOOK_URL") url else null }!!.start(hub, scope)
        val (_, body) = deliver()
        assertTrue(body, body.contains("\"kind\":\"Offline\"") && body.contains("\"severity\":\"warning\"") && body.contains("\"device_id\":\"0a1b2c3de4f5\""))
    }

    @Test fun `Telegram gets the alert from the bot, with a sound for a warning`() {
        TelegramFactory(base).create { mapOf("TELEGRAM_BOT_TOKEN" to "123:abc", "TELEGRAM_CHAT_ID" to "42")[it] }!!.start(hub, scope)
        val (_, body) = deliver()
        assertEquals("/bot123:abc/sendMessage", paths.single())
        assertTrue(body, body.contains("\"chat_id\":\"42\"") && body.contains("Battery offline\\nNo answer for 10 min") && body.contains("\"disable_notification\":false"))
    }

    @Test fun `Pushover gets the alert as a form, high priority for a warning`() {
        PushoverFactory(base).create { mapOf("PUSHOVER_TOKEN" to "app", "PUSHOVER_USER" to "me")[it] }!!.start(hub, scope)
        val (headers, body) = deliver()
        assertEquals("/1/messages.json", paths.single())
        assertEquals("application/x-www-form-urlencoded", headers["content-type"])
        assertEquals("token=app&user=me&title=Battery+offline&message=No+answer+for+10+min&priority=1", body)
    }

    @Test fun `a test sends a made-up alert and says where it went`() = runBlocking {
        val result = PushoverFactory(base).create { mapOf("PUSHOVER_TOKEN" to "app", "PUSHOVER_USER" to "me")[it] }!!.test()
        assertTrue(result.ok)
        assertEquals("Sent to 127.0.0.1", result.text)
        assertTrue(received.single().second.contains("title=Test+from+Venus+Local"))
    }

    @Test fun `a refused send says why, and the bot token appears nowhere`() = runBlocking {
        val refusing = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val answer = """{"ok":false,"error_code":400,"description":"Bad Request: chat not found"}""".toByteArray()
                exchange.sendResponseHeaders(400, answer.size.toLong())
                exchange.responseBody.use { it.write(answer) }
            }
            start()
        }
        try {
            val result = TelegramFactory("http://127.0.0.1:${refusing.address.port}").create { mapOf("TELEGRAM_BOT_TOKEN" to "123:abc", "TELEGRAM_CHAT_ID" to "42")[it] }!!.test()
            assertTrue(result.text, !result.ok && result.text.contains("chat not found") && !result.text.contains("123:abc"))
            // Nothing listens: a failure without a message still says something, without the token.
            val nowhere = TelegramFactory("http://127.0.0.1:1").create { mapOf("TELEGRAM_BOT_TOKEN" to "123:abc", "TELEGRAM_CHAT_ID" to "42")[it] }!!.test()
            assertTrue(nowhere.text, !nowhere.ok && !nowhere.text.contains("123:abc") && !nowhere.text.endsWith("null"))
        } finally {
            refusing.stop(0)
        }
    }

    @Test fun `not configured, not started`() {
        assertNull(NtfyFactory().create { null })
        assertNull(HomeAssistantWebhookFactory().create { null })
        assertNull(TelegramFactory().create { if (it == "TELEGRAM_BOT_TOKEN") "123:abc" else null })
        assertNull(PushoverFactory().create { if (it == "PUSHOVER_USER") "me" else null })
    }
}
