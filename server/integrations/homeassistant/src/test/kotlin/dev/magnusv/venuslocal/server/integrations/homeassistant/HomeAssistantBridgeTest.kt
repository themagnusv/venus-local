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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class HomeAssistantBridgeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val battery = FakeBattery()
    private val log = CopyOnWriteArrayList<String>()
    private val hub = object : Hub {
        override val batteries = MutableStateFlow<Map<String, Battery>>(mapOf(battery.id to battery))
        override val alerts = MutableSharedFlow<Alert>()
        override val zone: ZoneId = ZoneId.of("Europe/Kyiv")
        override fun log(line: String) { log += line }
    }

    /** Keeps the last retained message per topic, like a broker; delivers commands to the bridge. */
    private class FakePort : MqttPort {
        val retained = ConcurrentHashMap<String, String>()
        private val handlers = CopyOnWriteArrayList<Pair<String, (String, String) -> Unit>>()
        override fun connect(will: Pair<String, String>, onConnected: () -> Unit) = onConnected()
        override fun publish(topic: String, payload: String) {
            if (payload.isEmpty()) this.retained.remove(topic) else this.retained[topic] = payload
        }
        override fun subscribe(filter: String, handler: (topic: String, payload: String) -> Unit) { handlers += filter to handler }
        override fun close() = Unit
        fun send(topic: String, payload: String) = handlers
            .filter { (f, _) -> org.eclipse.paho.client.mqttv3.MqttTopic.isMatched(f, topic) }
            .forEach { (_, h) -> h(topic, payload) }
    }

    private val port = FakePort()

    @After fun close() = scope.cancel()

    private fun start(allowRisky: Boolean = false) = runBlocking {
        HomeAssistantBridge(hub, port, Topics("venus-local", "homeassistant"), allowRisky, scope).start()
        withTimeout(5_000) { while (port.retained["venus-local/0a1b2c3de4f5/setting/LedLight"] == null) delay(20) }
        // And the first announcement went out.
        withTimeout(5_000) { while (port.retained["homeassistant/select/venus_local_0a1b2c3de4f5/mode/config"] == null) delay(20) }
    }

    private fun config(component: String, objectId: String) = port.retained["homeassistant/$component/venus_local_0a1b2c3de4f5/$objectId/config"]

    @Test fun `announces readings, mode, settings and the clock button`() {
        start()
        assertTrue(config("sensor", "soc")!!.contains("\"device_class\":\"battery\""))
        assertTrue(config("sensor", "chargedTotalWh")!!.contains("\"state_class\":\"total_increasing\""))
        assertTrue(config("select", "mode")!!.contains("\"options\":[\"Self-consumption\",\"UPS\"]"))
        assertTrue(config("switch", "setting_LedLight")!!.contains("\"command_topic\":\"venus-local/0a1b2c3de4f5/setting/LedLight/set\""))
        assertTrue(config("number", "setting_DepthOfDischarge")!!.contains("\"min\":30,\"max\":88,\"step\":1"))
        assertTrue(config("button", "clock_sync") != null)
        // Switching the backup output off could cut what runs on it: read-only by default.
        assertTrue(config("binary_sensor", "setting_BackupPower") != null)
        assertEquals(null, config("switch", "setting_BackupPower"))

        assertEquals("ON", port.retained["venus-local/0a1b2c3de4f5/setting/LedLight"])
        assertEquals("88", port.retained["venus-local/0a1b2c3de4f5/setting/DepthOfDischarge"])
        assertEquals("UPS", port.retained["venus-local/0a1b2c3de4f5/mode"])
        assertEquals("online", port.retained["venus-local/0a1b2c3de4f5/availability"])
        assertTrue(port.retained["venus-local/0a1b2c3de4f5/status"]!!.contains("\"soc\":80"))
        assertEquals("online", port.retained["venus-local/bridge"])
    }

    @Test fun `commands become changes`() = runBlocking {
        start()
        port.send("venus-local/0a1b2c3de4f5/setting/LedLight/set", "OFF")
        port.send("venus-local/0a1b2c3de4f5/setting/DepthOfDischarge/set", "80.0")
        port.send("venus-local/0a1b2c3de4f5/mode/set", "Self-consumption")
        port.send("venus-local/0a1b2c3de4f5/setting/BackupPower/set", "OFF")
        port.send("venus-local/0a1b2c3de4f5/clock/sync", "PRESS")
        withTimeout(5_000) { while (battery.changes.size < 4) delay(20) }
        delay(200)
        assertEquals(Change.SetToggle(SettingId.LedLight, false), battery.changes[0])
        assertEquals(Change.SetNumber(SettingId.DepthOfDischarge, 80), battery.changes[1])
        assertEquals(Change.SelectMode(WorkMode.SelfConsumption), battery.changes[2])
        assertTrue(battery.changes[3] is Change.SetClock)
        assertEquals(4, battery.changes.size)
        assertTrue(log.toString(), log.any { it.contains("Backup output is read-only") })
    }

    @Test fun `with risky controls allowed the backup output is a switch`() {
        start(allowRisky = true)
        assertTrue(config("switch", "setting_BackupPower") != null)
        assertEquals(null, config("binary_sensor", "setting_BackupPower"))
    }

    @Test fun `a refused change puts the battery's value back`() = runBlocking {
        start()
        battery.outcome = Result.failure(IllegalStateException("The battery didn't take the change"))
        port.retained["venus-local/0a1b2c3de4f5/setting/LedLight"] = "OFF" // what Home Assistant shows optimistically
        port.send("venus-local/0a1b2c3de4f5/setting/LedLight/set", "OFF")
        withTimeout(5_000) { while (port.retained["venus-local/0a1b2c3de4f5/setting/LedLight"] != "ON") delay(20) }
    }

    @Test fun `entities a battery no longer has are removed`() = runBlocking {
        start()
        val caps = battery.device.capabilities as MutableStateFlow
        caps.value = dev.magnusv.venuslocal.core.device.Capabilities(caps.value.features, listOf(battery.led))
        withTimeout(5_000) { while (config("number", "setting_DepthOfDischarge") != null) delay(20) }
        assertTrue(config("switch", "setting_LedLight") != null)
    }

    @Test fun `a battery removed from the hub leaves Home Assistant and takes no commands`() = runBlocking {
        start()
        hub.batteries.value = emptyMap()
        withTimeout(5_000) { while (config("select", "mode") != null) delay(20) }
        withTimeout(5_000) { while (port.retained.keys.any { it.contains("0a1b2c3de4f5") }) delay(20) }
        val sent = battery.changes.size
        port.send("venus-local/0a1b2c3de4f5/setting/LedLight/set", "OFF")
        delay(200)
        assertTrue(battery.changes.size == sent)
    }
}
