package dev.magnusv.venuslocal.server.integrations.homeassistant

import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.Battery
import dev.magnusv.venuslocal.server.integration.Hub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.ZoneId

/**
 * Against a real Home Assistant with the MQTT integration set up. Opt-in:
 * `HA_E2E_BROKER=tcp://localhost:18830 HA_E2E_URL=http://localhost:18123 HA_E2E_TOKEN=... ./gradlew :server:integrations:homeassistant:test --tests '*E2E*'`
 */
class HomeAssistantE2E {
    private val broker = System.getenv("HA_E2E_BROKER")
    private val url = System.getenv("HA_E2E_URL")
    private val token = System.getenv("HA_E2E_TOKEN")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = HttpClient.newHttpClient()

    @After fun close() = scope.cancel()

    private fun call(method: String, path: String, body: String? = null): String {
        val request = HttpRequest.newBuilder(URI.create("$url$path"))
            .header("Authorization", "Bearer $token").header("Content-Type", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
            .build()
        return http.send(request, HttpResponse.BodyHandlers.ofString()).body()
    }

    /** entity_id to state, for this battery's entities. */
    private fun states(): Map<String, String> = Json.parseToJsonElement(call("GET", "/api/states")).jsonArray
        .map { it.jsonObject }
        .filter { it["entity_id"]!!.jsonPrimitive.content.contains("garage_battery") }
        .associate { it["entity_id"]!!.jsonPrimitive.content to it["state"]!!.jsonPrimitive.content }

    @Test fun `the battery shows up in Home Assistant and its controls work`() = runBlocking {
        assumeTrue("set HA_E2E_BROKER, HA_E2E_URL and HA_E2E_TOKEN", broker != null && url != null && token != null)
        val battery = FakeBattery()
        val hub = object : Hub {
            override val batteries = MutableStateFlow<Map<String, Battery>>(mapOf(battery.id to battery))
            override val alerts = MutableSharedFlow<Alert>()
            override val zone: ZoneId = ZoneId.of("Europe/Kyiv")
            override fun log(line: String) = println(line)
        }
        HomeAssistantBridge(hub, PahoPort(broker, null, null, hub::log), Topics("venus-local", "homeassistant"), false, scope).start()

        val states = withTimeout(30_000) {
            var s = states()
            while (s["select.garage_battery_mode"] != "UPS" || s["sensor.garage_battery_charge"] != "80") { delay(500); s = states() }
            s
        }
        println(states.toSortedMap().entries.joinToString("\n"))
        assertEquals("80", states["sensor.garage_battery_charge"])
        assertEquals("-500", states["sensor.garage_battery_grid_power"])
        assertEquals("88", states["number.garage_battery_depth_of_discharge"])
        assertEquals("on", states["binary_sensor.garage_battery_backup_output"])
        assertTrue(states.containsKey("button.garage_battery_sync_clock"))

        call("POST", "/api/services/switch/turn_off", """{"entity_id":"switch.garage_battery_led_light"}""")
        call("POST", "/api/services/number/set_value", """{"entity_id":"number.garage_battery_depth_of_discharge","value":80}""")
        call("POST", "/api/services/select/select_option", """{"entity_id":"select.garage_battery_mode","option":"Self-consumption"}""")
        call("POST", "/api/services/button/press", """{"entity_id":"button.garage_battery_sync_clock"}""")
        withTimeout(15_000) { while (battery.changes.size < 4) delay(200) }
        assertEquals(Change.SetToggle(SettingId.LedLight, false), battery.changes[0])
        assertEquals(Change.SetNumber(SettingId.DepthOfDischarge, 80), battery.changes[1])
        assertEquals(Change.SelectMode(WorkMode.SelfConsumption), battery.changes[2])
        assertTrue(battery.changes[3] is Change.SetClock)
    }
}
