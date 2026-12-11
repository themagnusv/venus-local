package dev.magnusv.venuslocal.server.api

import dev.magnusv.venuslocal.server.hub.HubConfig
import dev.magnusv.venuslocal.server.hub.alerts.AlertRules
import dev.magnusv.venuslocal.server.hub.api.installApi
import dev.magnusv.venuslocal.server.hub.db.SqliteHistoryRepository
import dev.magnusv.venuslocal.server.hub.integrations.IntegrationHost
import dev.magnusv.venuslocal.server.hub.setup.SetupCheck
import dev.magnusv.venuslocal.server.hub.status.ServerLife
import dev.magnusv.venuslocal.server.integration.Field
import dev.magnusv.venuslocal.server.integration.Hub
import dev.magnusv.venuslocal.server.integration.Integration
import dev.magnusv.venuslocal.server.integration.IntegrationFactory
import dev.magnusv.venuslocal.server.integration.Settings
import dev.magnusv.venuslocal.server.integration.TestResult
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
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
import java.nio.file.Files
import java.time.ZoneId

/** An integration for the page's routes: a URL, a locked user and a token. */
class PageTestFactory : IntegrationFactory {
    override val id = "pagetest"
    override val fields = listOf(Field("PT_URL", required = true), Field("PT_USER"), Field("PT_TOKEN", secret = true))
    override fun create(settings: Settings): Integration? {
        val url = settings["PT_URL"] ?: return null
        java.net.URI.create(url) // as the built-ins do: a bad address fails here
        return object : Integration {
            override fun start(hub: Hub, scope: CoroutineScope) = hub.report(true, "Sends to $url")
            override suspend fun test() = TestResult(true, "Sent to $url")
        }
    }
}

class IntegrationRoutesTest {
    private fun server(block: suspend io.ktor.server.testing.ApplicationTestBuilder.(ServerSettings) -> Unit) = testApplication {
        val dir = Files.createTempDirectory("integrations")
        val settings = ServerSettings(dir.resolve("settings.json"), null) { if (it == "PT_USER") "from-env" else null }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = IntegrationHost(null, ZoneId.of("Europe/Kyiv"), { settings.value(it) }, null, scope, enabled = settings::enabled, sends = { settings.sends(it.name) }) {}
            .also { it.start() }
        val repository = SqliteHistoryRepository("jdbc:sqlite:${dir.resolve("h.db")}")
        val api = ServerApi(
            "abc123", ZoneId.of("Europe/Kyiv"), ServerLife(dir).also { it.start() }, repository, dir, null, null, null, host,
            AlertRules(HubConfig.AlertSettings(lowBatteryPercent = 20, offlineMinutes = 10)), SetupCheck(null, null, repository::devices), null,
            serverSettings = settings, rawLogs = false,
        )
        application {
            installApi(null)
            routing { with(api) { serverRoutes() } }
        }
        block(settings)
    }

    private fun json(body: String): io.ktor.client.request.HttpRequestBuilder.() -> Unit = { contentType(ContentType.Application.Json); setBody(body) }

    @Test fun `settings are stored, secrets never come back, a blank secret keeps the stored one, locked ones refuse`() = server { settings ->
        val first = client.get("/api/v2/integrations").bodyAsText()
        assertTrue(first, first.contains("\"id\":\"pagetest\",\"configured\":false"))
        assertTrue(first, first.contains("{\"name\":\"PT_USER\",\"secret\":false,\"required\":false,\"locked\":true,\"set\":true,\"value\":\"from-env\"}"))

        val saved = client.put("/api/v2/integrations/pagetest", json("""{"values":{"PT_URL":"https://example.test/a","PT_TOKEN":"tk_123"}}"""))
        assertEquals(HttpStatusCode.OK, saved.status)
        val text = saved.bodyAsText()
        assertTrue(text, text.contains("\"configured\":true") && text.contains("Sends to https://example.test/a"))
        assertFalse(text, text.contains("tk_123"))
        assertTrue(text, text.contains("{\"name\":\"PT_TOKEN\",\"secret\":true,\"required\":false,\"locked\":false,\"set\":true}"))

        // A blank secret keeps it; a locked field with a new value is refused; an unknown one too.
        client.put("/api/v2/integrations/pagetest", json("""{"values":{"PT_URL":"https://example.test/b","PT_TOKEN":""}}"""))
        assertEquals("tk_123", settings.value("PT_TOKEN"))
        assertEquals(HttpStatusCode.Conflict, client.put("/api/v2/integrations/pagetest", json("""{"values":{"PT_USER":"someone"}}""")).status)
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v2/integrations/pagetest", json("""{"values":{"OTHER":"x"}}""")).status)
        assertEquals(HttpStatusCode.NotFound, client.put("/api/v2/integrations/nothing", json("""{}""")).status)

        assertEquals("""{"ok":true,"text":"Sent to https://example.test/b"}""", client.post("/api/v2/integrations/pagetest/test").bodyAsText())
        val off = client.put("/api/v2/integrations/pagetest", json("""{"enabled":false}""")).bodyAsText()
        assertTrue(off, off.contains("\"enabled\":false") && off.contains("Switched off"))
        assertEquals(HttpStatusCode.NotFound, client.post("/api/v2/integrations/nothing/test").status)
    }

    @Test fun `alert kinds are switched on and off`() = server {
        assertTrue(client.get("/api/v2/alerts/kinds").bodyAsText().contains("\"GridLost\":true"))
        val changed = client.put("/api/v2/alerts/kinds", json("""{"GridLost":false,"GridBack":false}""")).bodyAsText()
        assertTrue(changed, changed.contains("\"GridLost\":false") && changed.contains("\"GridBack\":false") && changed.contains("\"LowBattery\":true"))
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v2/alerts/kinds", json("""{"Nope":false}""")).status)
    }

    @Test fun `settings it can't start with are refused before storing, and say nothing of the value`() = server { settings ->
        client.put("/api/v2/integrations/pagetest", json("""{"values":{"PT_URL":"https://example.test/a","PT_TOKEN":"tk_123"}}"""))
        val bad = client.put("/api/v2/integrations/pagetest", json("""{"values":{"PT_URL":"https://example.test/my secret topic"}}"""))
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertFalse(bad.bodyAsText(), bad.bodyAsText().contains("secret topic"))
        assertEquals("https://example.test/a", settings.value("PT_URL"))
        // A required one can't be emptied (the switch turns it off); an optional secret can be removed by name.
        assertEquals(HttpStatusCode.BadRequest, client.put("/api/v2/integrations/pagetest", json("""{"values":{"PT_URL":""}}""")).status)
        assertEquals(HttpStatusCode.OK, client.put("/api/v2/integrations/pagetest", json("""{"clear":["PT_TOKEN"]}""")).status)
        assertEquals(null, settings.value("PT_TOKEN"))
    }
}
