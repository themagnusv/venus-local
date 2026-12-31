package dev.magnusv.venuslocal.server.integrations.homeassistant

import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.setting.SettingId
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
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.testcontainers.DockerClientFactory
import org.testcontainers.containers.GenericContainer
import org.testcontainers.utility.DockerImageName
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** The bridge against a real mosquitto, the way Home Assistant's broker sees it. Skipped without Docker. */
class RealBrokerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var broker: GenericContainer<*>? = null

    @After fun close() {
        scope.cancel()
        broker?.stop()
    }

    @Test fun `discovery is retained on the broker and commands come back as changes`() = runBlocking {
        assumeTrue("Docker not available", runCatching { DockerClientFactory.instance().isDockerAvailable }.getOrDefault(false))
        val container = GenericContainer(DockerImageName.parse("eclipse-mosquitto:2.0.21"))
            .withExposedPorts(1883)
            .withCommand("mosquitto", "-c", "/mosquitto-no-auth.conf")
            .also { it.start(); broker = it }
        val url = "tcp://${container.host}:${container.getMappedPort(1883)}"

        val battery = FakeBattery()
        val hub = object : Hub {
            override val batteries = MutableStateFlow<Map<String, Battery>>(mapOf(battery.id to battery))
            override val alerts = MutableSharedFlow<Alert>()
            override val zone: ZoneId = ZoneId.of("Europe/Kyiv")
            override fun log(line: String) = println(line)
        }
        HomeAssistantBridge(hub, PahoPort(url, null, null, hub::log), Topics("venus-local", "homeassistant"), false, scope).start()

        // Home Assistant's side: everything under the discovery prefix, retained.
        val seen = ConcurrentHashMap<String, String>()
        val ha = MqttClient(url, "home-assistant", MemoryPersistence()).apply {
            connect()
            subscribe("homeassistant/#") { topic, message -> seen[topic] = message.payload.decodeToString() }
            subscribe("venus-local/#") { topic, message -> seen[topic] = message.payload.decodeToString() }
        }
        withTimeout(15_000) { while (!seen.containsKey("homeassistant/switch/venus_local_0a1b2c3de4f5/setting_LedLight/config")) delay(50) }
        withTimeout(5_000) { while (seen["venus-local/0a1b2c3de4f5/setting/LedLight"] != "ON") delay(50) }

        ha.publish("venus-local/0a1b2c3de4f5/setting/LedLight/set", "OFF".toByteArray(), 1, false)
        withTimeout(10_000) { while (battery.changes.isEmpty()) delay(50) }
        assertEquals(Change.SetToggle(SettingId.LedLight, false), battery.changes.single())

        // The server that had the battery before dies: the broker sends its last word only now.
        MqttClient(url, "server-before", MemoryPersistence()).run { connect(); publish("venus-local/bridge", "offline".toByteArray(), 1, true); disconnect(); close() }
        delay(300)
        withTimeout(5_000) { while (seen["venus-local/bridge"] != "online") delay(50) }
        ha.disconnect()
        ha.close()
    }
}
