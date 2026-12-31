package dev.magnusv.venuslocal.server.api

import dev.magnusv.venuslocal.server.LogBuffer
import dev.magnusv.venuslocal.server.cloud.CloudActivity
import dev.magnusv.venuslocal.server.hub.HubConfig
import dev.magnusv.venuslocal.server.hub.alerts.AlertRules
import dev.magnusv.venuslocal.server.hub.api.installApi
import dev.magnusv.venuslocal.server.hub.db.SqliteHistoryRepository
import dev.magnusv.venuslocal.server.hub.integrations.IntegrationHost
import dev.magnusv.venuslocal.server.hub.setup.SetupCheck
import dev.magnusv.venuslocal.server.hub.status.ServerLife
import io.ktor.client.request.get
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.util.zip.ZipInputStream

/** A server with one battery that calls from 192.168.0.101 and is low. */
fun testServerApi(dir: java.nio.file.Path = Files.createTempDirectory("server"), serverSettings: ServerSettings? = null): ServerApi {
    val repository = SqliteHistoryRepository("jdbc:sqlite:${dir.resolve("history.db")}")
    repository.upsertDevice("0a1b2c3de4f5", "Garage", "Venus E 3.0", "192.168.0.101", 151)
    val activity = CloudActivity()
    val now = Instant.now()
    for (i in 3 downTo 0) {
        activity.note("time", "192.168.0.101", "/app/neng/getDateInfoeu.php?uid=123456789012345678901234&aid=VNSE3-0&sv=151", emptyMap(), now.minusSeconds(i * 600L))
        activity.note("upload", "192.168.0.101", "/data-upload/v1/venus/x", emptyMap(), now.minusSeconds(i * 300L))
    }
    val rules = AlertRules(HubConfig.AlertSettings(lowBatteryPercent = 20, offlineMinutes = 10))
    rules.onReading("0a1b2c3de4f5", "Garage", 15, now)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val integrations = IntegrationHost(null, ZoneId.of("Europe/Kyiv"), { null }, null, scope) {}.also { it.start() }
    val life = ServerLife(dir).also { it.start() }
    val logs = LogBuffer().apply { add("https ACCEPT POST /data-upload/v1/venus/x from 192.168.0.101") }
    return ServerApi(
        "abc123", ZoneId.of("Europe/Kyiv"), life, repository, dir, activity, null, null, integrations, rules,
        SetupCheck(activity, null, repository::devices), logs, settings = { mapOf("API_TOKEN" to "secret", "NTFY_URL" to "https://ntfy.sh/secret-topic", "TZ" to "Europe/Kyiv") },
        serverSettings = serverSettings,
    )
}

class ServerApiTest {
    private fun server(block: suspend io.ktor.server.testing.ApplicationTestBuilder.() -> Unit) = testApplication {
        val api = testServerApi()
        application {
            installApi(null)
            routing { with(api) { serverRoutes() } }
        }
        block()
    }

    @Test fun `server info, activity and active alerts`() = server {
        val info = client.get("/api/v2/server").bodyAsText()
        assertFalse(info, info.contains("peer")) // one server: nothing about a second
        assertTrue(info, info.contains("\"version\":\"abc123\"") && info.contains("\"historyStore\":\"SQLite\"") && info.contains("\"last7Days\":1.0"))
        val activity = client.get("/api/v2/activity").bodyAsText()
        assertTrue(activity, activity.contains("\"deviceId\":\"0a1b2c3de4f5\"") && activity.contains("\"cloudId\":\"123456789012345678901234\"") &&
            activity.contains("\"timeRequestEverySeconds\":600") && activity.contains("\"uploadEverySeconds\":300"))
        val alerts = client.get("/api/v2/alerts/active").bodyAsText()
        assertTrue(alerts, alerts.contains("\"kind\":\"LowBattery\"") && alerts.contains("\"deviceName\":\"Garage\""))
        // The test integration is found; without the settings store its settings aren't listed.
        assertTrue(client.get("/api/v2/integrations").bodyAsText().contains("\"id\":\"pagetest\",\"configured\":false"))
    }

    @Test fun `the support package is a masked zip`() = server {
        val response = client.get("/api/v2/support?days=2")
        assertTrue(response.headers[HttpHeaders.ContentDisposition]!!.contains("venus-local-support-"))
        val files = ZipInputStream(ByteArrayInputStream(response.readRawBytes())).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
        }
        assertTrue(files.keys.toString(), files.keys.containsAll(listOf("README.txt", "server.json", "setup.json", "activity.json", "log.txt", "settings.txt")))
        files.forEach { (name, text) -> assertFalse("$name: $text", text.contains("192.168.0.101") || text.contains("0a1b2c3de4f5") || text.contains("secret")) }
        assertTrue(files.getValue("settings.txt"), files.getValue("settings.txt").contains("API_TOKEN=(set)") && files.getValue("settings.txt").contains("NTFY_URL=https://ntfy.sh/…"))
        assertTrue(files.getValue("activity.json").contains("\"address\": \"ip-1\""))
    }

    @Test fun `raw-log retention is changed in the page, locked while env sets it, kept after the line goes`() {
        val dir = Files.createTempDirectory("settings")
        val file = dir.resolve("settings.json")
        val open = ServerSettings(file, null)
        assertEquals(24L, open.logKeepHours)
        assertEquals(ServerSettings.Change.OutOfRange, open.setLogKeepHours(0))
        assertEquals(ServerSettings.Change.Ok, open.setLogKeepHours(72))
        assertEquals(72L, ServerSettings(file, null).logKeepHours)
        val fromEnv = ServerSettings(file, 48)
        assertEquals(48L, fromEnv.logKeepHours)
        assertEquals(ServerSettings.Change.Locked, fromEnv.setLogKeepHours(24))
        val after = ServerSettings(file, null)
        assertEquals(48L, after.logKeepHours)
        assertFalse(after.logKeepLocked)
    }

    @Test fun `the settings routes`() = testApplication {
        val dir = Files.createTempDirectory("settings")
        val api = testServerApi(dir, ServerSettings(dir.resolve("settings.json"), null))
        Files.writeString(dir.resolve("cloud-2026-12-09T10.jsonl"), "x".repeat(100))
        application {
            installApi(null)
            routing { with(api) { serverRoutes() } }
        }
        assertEquals("""{"logKeepHours":{"value":24,"locked":false,"min":1,"max":2160}}""", client.get("/api/v2/server/settings").bodyAsText())
        val put = client.put("/api/v2/server/settings/logKeepHours") { contentType(ContentType.Application.Json); setBody("""{"value":168}""") }
        assertEquals(HttpStatusCode.OK, put.status)
        assertTrue(put.bodyAsText().contains("\"value\":168"))
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v2/server/settings/logKeepHours") { contentType(ContentType.Application.Json); setBody("""{"value":5000}""") }.status)
        assertTrue(client.get("/api/v2/server").bodyAsText().contains("\"logBytes\":100"))
    }

    @Test fun `a locked setting is refused through the route`() = testApplication {
        val dir = Files.createTempDirectory("settings")
        val api = testServerApi(dir, ServerSettings(dir.resolve("settings.json"), 48))
        application {
            installApi(null)
            routing { with(api) { serverRoutes() } }
        }
        assertTrue(client.get("/api/v2/server/settings").bodyAsText().contains("\"value\":48,\"locked\":true"))
        assertEquals(HttpStatusCode.Conflict, client.put("/api/v2/server/settings/logKeepHours") { contentType(ContentType.Application.Json); setBody("""{"value":24}""") }.status)
    }

    @Test fun `integration settings follow the env rule, keep secrets in a private file, and remember switches`() {
        val dir = Files.createTempDirectory("settings")
        val file = dir.resolve("settings.json")
        val env = mutableMapOf("NTFY_URL" to "https://ntfy.sh/from-env")
        val settings = ServerSettings(file, null) { env[it] }
        settings.adopt(listOf("NTFY_URL", "NTFY_TOKEN"))
        assertTrue(settings.locked("NTFY_URL"))
        assertFalse(settings.setValues(mapOf("NTFY_URL" to "https://elsewhere")))
        assertTrue(settings.setValues(mapOf("NTFY_TOKEN" to "tk_secret")))
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        settings.setEnabled("ntfy", false)
        settings.setSends(mapOf("GridLost" to false))
        // The line goes from .env: the copied value stays and can change now.
        env.clear()
        val later = ServerSettings(file, null) { env[it] }
        assertEquals("https://ntfy.sh/from-env", later.value("NTFY_URL"))
        assertFalse(later.locked("NTFY_URL"))
        assertEquals("tk_secret", later.value("NTFY_TOKEN"))
        assertFalse(later.enabled("ntfy"))
        assertFalse(later.sends("GridLost"))
        assertTrue(later.sends("LowBattery"))
        assertTrue(later.setValues(mapOf("NTFY_TOKEN" to "")))
        assertEquals(null, later.value("NTFY_TOKEN"))
    }
}
