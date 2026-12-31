package dev.magnusv.venuslocal.server.hub.integrations

import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.driver.marstek.MarstekVenusDriver
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.devices.DeviceHost
import dev.magnusv.venuslocal.server.hub.devices.FakeRelay
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Field
import dev.magnusv.venuslocal.server.integration.Hub
import dev.magnusv.venuslocal.server.integration.Integration
import dev.magnusv.venuslocal.server.integration.IntegrationFactory
import dev.magnusv.venuslocal.server.integration.Settings
import dev.magnusv.venuslocal.server.integration.Severity
import dev.magnusv.venuslocal.server.integration.TestResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

/** Registered in this test's META-INF/services, like a plugin would be. */
class RecordingFactory : IntegrationFactory {
    override val id = "recording"
    override fun create(settings: Settings): Integration? = settings["RECORDING"]?.let {
        Integration { hub, scope ->
            started = hub
            scope.launch { hub.alerts.collect { alerts += it } }
        }
    }

    companion object {
        @Volatile var started: Hub? = null
        val alerts = CopyOnWriteArrayList<Alert>()
    }
}

class BrokenFactory : IntegrationFactory {
    override val id = "broken"
    override fun create(settings: Settings): Integration = Integration { _, _ -> error("boom") }
}

/** Starts with whatever SETTING says at the time, and tests by reporting it. */
class SettingsFactory : IntegrationFactory {
    override val id = "settings"
    override val fields = listOf(Field("SETTING", required = true), Field("SECRET", secret = true))
    override fun create(settings: Settings): Integration? {
        val value = settings["SETTING"] ?: return null
        return object : Integration {
            override fun start(hub: Hub, scope: CoroutineScope) {
                starts += value
                scope.launch { hub.alerts.collect { received += it.kind } }
                scope.coroutineContext[kotlinx.coroutines.Job]!!.invokeOnCompletion { stops += value }
            }
            override suspend fun test() = TestResult(true, "running with $value")
        }
    }

    companion object {
        val starts = CopyOnWriteArrayList<String>()
        val stops = CopyOnWriteArrayList<String>()
        val received = CopyOnWriteArrayList<AlertKind>()
    }
}

class IntegrationHostTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun close() = scope.cancel()

    @Test fun `integrations are found, get alerts and batteries, and a broken one doesn't stop the rest`() = runBlocking {
        val relay = FakeRelay()
        val devices = DeviceHost(MarstekVenusDriver(), relay, { listOf(FakeRelay.BATTERY) }, scope).also { it.start() }
        val log = CopyOnWriteArrayList<String>()
        val host = IntegrationHost(devices, ZoneId.of("Europe/Kyiv"), { if (it == "RECORDING") "1" else null }, null, scope) { log += it }
        host.start()
        assertTrue(log.toString(), log.any { it.contains("broken failed to start") })
        assertTrue(log.toString(), log.contains("integrations: recording"))

        val hub = RecordingFactory.started!!
        val battery = withTimeout(5_000) {
            while (hub.batteries.value.isEmpty()) delay(20)
            hub.batteries.value.getValue("0a1b2c3de4f5")
        }
        assertEquals("Venus E 3.0", battery.model)
        withTimeout(5_000) { while (battery.device.capabilities.value.setting(SettingId.LedLight) == null) delay(20) }
        assertTrue(battery.apply(Change.SetToggle(SettingId.LedLight, false)).isSuccess)
        assertEquals(listOf("cd=59,led=0"), relay.sent)

        val alert = Alert("0a1b2c3de4f5", "Battery", AlertKind.LowBattery, Severity.Warning, "Low", "20 %", Instant.now())
        host.publish(alert)
        withTimeout(5_000) { while (RecordingFactory.alerts.isEmpty()) delay(20) }
        assertEquals(listOf(alert), RecordingFactory.alerts)
    }

    @Test fun `one integration starts again with new settings, switches off, is tested, and kinds can be left out`() = runBlocking {
        val values = mutableMapOf("SETTING" to "first")
        var on = true
        val host = IntegrationHost(null, ZoneId.of("Europe/Kyiv"), { values[it] }, null, scope, enabled = { on }, sends = { it != AlertKind.GridLost }) {}
        host.start()
        assertEquals(listOf("first"), SettingsFactory.starts)
        assertEquals(TestResult(true, "running with first"), host.test("settings"))
        assertEquals(setOf("SETTING", "SECRET"), host.fieldNames().intersect(setOf("SETTING", "SECRET")))

        values["SETTING"] = "second"
        assertTrue(host.restart("settings"))
        withTimeout(5_000) { while (SettingsFactory.stops.isEmpty()) delay(20) }
        assertEquals(listOf("first", "second"), SettingsFactory.starts)
        assertEquals(listOf("first"), SettingsFactory.stops)

        delay(100) // it subscribes
        host.publish(Alert(null, "Battery", AlertKind.GridLost, Severity.Info, "", "", Instant.now()))
        host.publish(Alert(null, "Battery", AlertKind.GridBack, Severity.Info, "", "", Instant.now()))
        withTimeout(5_000) { while (SettingsFactory.received.isEmpty()) delay(20) }
        delay(100)
        assertEquals(listOf(AlertKind.GridBack), SettingsFactory.received)

        on = false
        host.restart("settings")
        val status = host.statuses().first { it.id == "settings" }
        assertTrue(!status.enabled && status.ok == null)
        assertEquals(false, host.test("settings")!!.ok)
        assertEquals(null, host.test("nothing"))
        assertTrue(!host.restart("nothing"))
    }

    @Test fun `what needs the batteries runs only on the server they are on, notifiers on both`() = runBlocking {
        val role = PairRole(paired = true)
        role.peerSays(answeredMillisAgo = 0, winsTie = false)
        RecordingFactory.started = null
        val host = IntegrationHost(null, ZoneId.of("Europe/Kyiv"), { if (it == "BRIDGE" || it == "RECORDING") "1" else null }, null, scope, role = role, settleMillis = 300) {}
        host.start()
        delay(700)
        assertTrue(RecordingFactory.started != null)
        assertEquals(emptyList<String>(), BridgeFactory.events)
        assertEquals("Runs on the other server", host.statuses().single { it.id == "bridge" }.text)
        delay(20)
        role.answered()
        delay(150)
        assertEquals(emptyList<String>(), BridgeFactory.events)
        withTimeout(5_000) { while (BridgeFactory.events.isEmpty()) delay(20) }
        delay(20)
        role.peerSays(answeredMillisAgo = 0, winsTie = false)
        withTimeout(5_000) { while (BridgeFactory.events.size < 2) delay(20) }
        assertEquals(listOf("start", "stop"), BridgeFactory.events)
    }
}

/** Shows the batteries somewhere, like Home Assistant's. */
class BridgeFactory : IntegrationFactory {
    override val id = "bridge"
    override val needsBatteries = true
    override fun create(settings: Settings): Integration? = settings["BRIDGE"]?.let {
        Integration { _, scope ->
            events += "start"
            scope.coroutineContext[kotlinx.coroutines.Job]!!.invokeOnCompletion { events += "stop" }
        }
    }

    companion object { val events = CopyOnWriteArrayList<String>() }
}
