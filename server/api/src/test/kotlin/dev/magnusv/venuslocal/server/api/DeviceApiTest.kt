package dev.magnusv.venuslocal.server.api

import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.driver.marstek.MarstekVenusDriver
import dev.magnusv.venuslocal.server.hub.api.installApi
import dev.magnusv.venuslocal.server.api.auth.ApiAuth
import dev.magnusv.venuslocal.server.hub.devices.DeviceHost
import dev.magnusv.venuslocal.server.hub.devices.FakeRelay
import dev.magnusv.venuslocal.server.api.auth.sessionRoutes
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.sse.sse
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlinx.coroutines.flow.first
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds

class DeviceApiTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val relay = FakeRelay()
    private val forgotten = mutableListOf<String>()
    private val host = DeviceHost(MarstekVenusDriver(), relay, { listOf(FakeRelay.BATTERY) }, scope, forgetRecord = { forgotten += it; true })

    @After fun close() = scope.cancel()

    private fun api(token: String? = null, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        host.start()
        runBlocking {
            withTimeout(5_000) {
                while (host.devices.value["0a1b2c3de4f5"]?.device?.capabilities?.value?.get<WorkModeControl>() == null) delay(20)
            }
        }
        application {
            installApi(token?.let { ApiAuth(it, null) })
            routing { with(DeviceApi(host, ZoneId.of("Europe/Kyiv"), heartbeat = 200.milliseconds)) { deviceRoutes() } }
        }
        block()
    }

    @Test fun `lists batteries with their settings`() = api {
        val devices = client.get("/api/v2/devices").bodyAsText()
        assertTrue(devices, devices.contains("\"id\":\"0a1b2c3de4f5\"") && devices.contains("\"modes\":[\"SelfConsumption\",\"AiOptimization\",\"Manual\",\"Ups\"]"))
        val settings = client.get("/api/v2/devices/0a1b2c3de4f5/settings").bodyAsText()
        assertTrue(settings, settings.contains("""{"id":"LedLight","kind":"toggle","value":true,"readable":true}"""))
        assertTrue(settings, settings.contains(""""id":"DepthOfDischarge","kind":"number","value":88,"readable":true,"unit":"%","min":30,"max":88,"step":1"""))
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v2/devices/nothing").status)
    }

    @Test fun `a change goes to the battery once and answers with its outcome`() = api {
        val led = client.put("/api/v2/devices/0a1b2c3de4f5/settings/LedLight") { contentType(ContentType.Application.Json); setBody("""{"value":false}""") }
        assertEquals(HttpStatusCode.OK, led.status)
        assertEquals("""{"ok":true}""", led.bodyAsText())
        assertEquals(listOf("cd=59,led=0"), relay.sent)

        val wrongType = client.put("/api/v2/devices/0a1b2c3de4f5/settings/LedLight") { contentType(ContentType.Application.Json); setBody("""{"value":3}""") }
        assertEquals(HttpStatusCode.BadRequest, wrongType.status)
        val outOfRange = client.put("/api/v2/devices/0a1b2c3de4f5/settings/DepthOfDischarge") { contentType(ContentType.Application.Json); setBody("""{"value":95}""") }
        assertEquals(HttpStatusCode.BadRequest, outOfRange.status)
        val unknown = client.put("/api/v2/devices/0a1b2c3de4f5/settings/Nothing") { contentType(ContentType.Application.Json); setBody("""{"value":1}""") }
        assertEquals(HttpStatusCode.NotFound, unknown.status)
        assertEquals(listOf("cd=59,led=0"), relay.sent)

        val mode = client.put("/api/v2/devices/0a1b2c3de4f5/mode") { contentType(ContentType.Application.Json); setBody("""{"mode":"Manual"}""") }
        assertEquals(HttpStatusCode.OK, mode.status)
        assertEquals("cd=2,md=1", relay.sent.last())
    }

    @Test fun `the schedule comes with what a rule may do`() = api {
        val schedule = client.get("/api/v2/devices/0a1b2c3de4f5/schedule")
        assertEquals(HttpStatusCode.OK, schedule.status)
        val body = schedule.bodyAsText()
        assertTrue(body, body.contains(""""maxRules":9""") && body.contains(""""actions":["Charge","Discharge","SelfConsumption"]"""))
    }

    @Test fun `removing a battery forgets it and stops controlling it`() = api {
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/v2/devices/0a1b2c3de4f5").status)
        assertEquals(listOf("0a1b2c3de4f5"), forgotten)
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v2/devices/0a1b2c3de4f5").status)
        assertEquals(HttpStatusCode.NotFound, client.delete("/api/v2/devices/0a1b2c3de4f5").status)
    }

    @Test fun `the token guards API v2 too`() = api(token = "secret") {
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v2/devices").status)
        assertEquals(HttpStatusCode.OK, client.get("/api/v2/devices") { header("Authorization", "Bearer secret") }.status)
    }

    @Test fun `events start with the current values`() = api {
        val sse = createClient { install(SSE) }
        sse.sse("/api/v2/events") {
            // Current values arrive in no particular order; wait until each kind has shown up once.
            val seen = mutableMapOf<String, String>()
            withTimeout(10_000) {
                incoming.takeWhile { event ->
                    seen.putIfAbsent(event.event!!, event.data!!)
                    !seen.keys.containsAll(listOf("status", "online", "mode", "setting"))
                }.collect()
            }
            assertTrue(seen["status"]!!, seen["status"]!!.contains("\"soc\":80"))
            assertTrue(seen["mode"]!!, seen["mode"]!!.contains("\"mode\":\"SelfConsumption\""))
        }
    }

    @Test fun `the event stream says ping while the battery is quiet`() = api {
        val sse = createClient { install(SSE) }
        sse.sse("/api/v2/events") {
            withTimeout(5_000) { incoming.first { it.event == "ping" } }
        }
    }

    @Test fun `docs-api-v2 describes exactly the routes there are`() = testApplication {
        var registered = emptySet<String>()
        application {
            installApi(null)
            routing {
                with(DeviceApi(host, ZoneId.of("Europe/Kyiv"))) { deviceRoutes() }
                with(testServerApi(serverSettings = ServerSettings(java.nio.file.Files.createTempDirectory("s").resolve("settings.json"), null))) { serverRoutes() }
                sessionRoutes(ApiAuth(null, null))
                registered = (this as RoutingNode).getAllRoutes().mapNotNull { route ->
                    val method = (route.selector as? HttpMethodRouteSelector)?.method?.value?.lowercase() ?: return@mapNotNull null
                    "$method ${route.parent.toString().removeSuffix("/")}"
                }.toSet()
            }
        }
        startApplication()
        // Paths at two spaces, their operations at four, as written in the file.
        var path = ""
        val documented = File("../../docs/api-v2.yaml").readLines().mapNotNull { line ->
            Regex("""^  (/api/v2\S*):""").find(line)?.let { path = it.groupValues[1] }
            Regex("""^    (get|put|post|delete):""").find(line)?.let { "${it.groupValues[1]} $path" }
        }.toSet()
        assertEquals(documented.sorted(), registered.sorted())
    }
}
