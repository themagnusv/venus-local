package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.driver.marstek.MarstekVenusDriver
import dev.magnusv.venuslocal.driver.marstek.VenusDriverConstants
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

/** A unit without Bluetooth, reached only through a (fake) hub: settings read and written over MQTT. */
class MqttDeviceTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hub = FakeHub()
    private val untested = MutableStateFlow(false)
    private val device = MarstekVenusDriver().open(
        DeviceIdentity(
            id = "0a1b2c3de4f5",
            driverId = VenusDriverConstants.DRIVER_ID,
            model = "Venus E 3.0",
            name = "Test",
            addresses = DeviceAddresses(host = null, port = null, bluetooth = "0A:1B:2C:3D:E4:F5"),
            properties = mapOf(VenusDriverConstants.PROP_MODEL to VenusModel.VenusE3.name, VenusDriverConstants.PROP_FIRMWARE to "148"),
        ),
        DriverEnvironment(
            scope, ble = null,
            network = object : LocalNetwork {
                override fun localIpv4(): String? = null
                override fun prefixLength(): Int? = null
            },
            mqtt = hub, untested = untested,
        ),
    )

    @After fun close() {
        device.close()
        scope.cancel()
    }

    private suspend fun <T> await(block: () -> T?): T = withTimeout(5_000) {
        var value = block()
        while (value == null) { kotlinx.coroutines.delay(20); value = block() }
        value
    }

    @Test fun `settings come from the MQTT status and changes go out as MQTT requests`() = runBlocking {
        val led = await { device.capabilities.value.setting(SettingId.LedLight) as? ToggleSetting }
        assertEquals(true, await { led.value.value })
        assertTrue(led.readable)
        assertTrue(led.set(false).isSuccess)
        assertEquals(false, led.value.value)

        val dod = device.capabilities.value.setting(SettingId.DepthOfDischarge) as NumberSetting
        assertEquals(88, await { dod.value.value })
        assertTrue(dod.set(80).isSuccess)
        assertEquals(listOf("cd=59,led=0", "cd=56,dod=80"), hub.sent)
        assertTrue(device.remoteControl.first { it })
    }

    @Test fun `untested routes only with the testing switch`() = runBlocking {
        // Verified on the E 3.0 only: on a Venus D the same MQTT command is an untested route.
        val d = MarstekVenusDriver().open(
            DeviceIdentity(
                id = "0a1b2c3de4f6", driverId = VenusDriverConstants.DRIVER_ID, model = "Venus D", name = "D",
                addresses = DeviceAddresses(host = null, port = null, bluetooth = "0A:1B:2C:3D:E4:F6"),
                properties = mapOf(VenusDriverConstants.PROP_MODEL to VenusModel.VenusD.name, VenusDriverConstants.PROP_FIRMWARE to "148"),
            ),
            DriverEnvironment(scope, ble = null, network = object : LocalNetwork {
                override fun localIpv4(): String? = null
                override fun prefixLength(): Int? = null
            }, mqtt = hub, untested = untested),
        )
        await { d.remoteControl.value.takeIf { it } }
        kotlinx.coroutines.delay(300) // capabilities rebuild once the hub link is seen
        assertNull(d.capabilities.value.setting(SettingId.LedLight))
        untested.value = true
        await { d.capabilities.value.setting(SettingId.LedLight) }
        d.close()
    }

    @Test fun `schedule rules and modes over MQTT`() = runBlocking {
        val schedule = await { device.capabilities.value.get<ScheduleControl>() }
        assertEquals(emptyList<ScheduleRule>(), await { schedule.rules.value })
        val rule = ScheduleRule(0, LocalTime.of(2, 5), LocalTime.of(3, 45), setOf(DayOfWeek.MONDAY), ScheduleAction.Charge, Power(500), enabled = false)
        val saved = schedule.save(rule)
        assertTrue(saved.exceptionOrNull()?.toString(), saved.isSuccess)
        assertEquals(listOf(rule), await { schedule.rules.value?.takeIf { it.isNotEmpty() } })
        assertTrue(schedule.delete(0).isSuccess)
        assertEquals("cd=3,md=1,nm=0,bt=00:00,et=00:00,wk=0,vv=0,as=0", hub.sent.last())

        // The fixture is in UPS (slot 9 on): leaving it disables slot 9, then switches the mode.
        val modes = device.capabilities.value.get<WorkModeControl>()!!
        assertEquals(WorkMode.Ups, await { device.status.value?.workMode })
        val sent = hub.sent.size
        assertTrue(modes.select(WorkMode.SelfConsumption).isSuccess)
        assertEquals(listOf("cd=3,md=1,nm=9,bt=00:00,et=23:59,wk=127,vv=-2200,as=0", "cd=2,md=0"), hub.sent.drop(sent))
    }

    @Test fun `with the hub answering, the battery's local API is never polled`() = runBlocking {
        val battery = java.net.DatagramSocket(0, java.net.InetAddress.getLoopbackAddress())
        battery.soTimeout = 100
        val datagrams = java.util.concurrent.atomic.AtomicInteger()
        val listener = kotlin.concurrent.thread(isDaemon = true) {
            val buf = ByteArray(2048)
            while (!battery.isClosed) runCatching { battery.receive(java.net.DatagramPacket(buf, buf.size)); datagrams.incrementAndGet() }
        }
        val local = MarstekVenusDriver().open(
            DeviceIdentity(
                id = "0a1b2c3de4f5", driverId = VenusDriverConstants.DRIVER_ID, model = "Venus E 3.0", name = "Local",
                addresses = DeviceAddresses(host = "127.0.0.1", port = battery.localPort, bluetooth = "0A:1B:2C:3D:E4:F5"),
                properties = mapOf(VenusDriverConstants.PROP_MODEL to VenusModel.VenusE3.name, VenusDriverConstants.PROP_FIRMWARE to "148"),
            ),
            DriverEnvironment(scope, ble = null, network = object : LocalNetwork {
                override fun localIpv4(): String? = null
                override fun prefixLength(): Int? = null
            }, mqtt = hub, pollIntervalMillis = 100),
        )
        val status = await { local.status.value }
        assertEquals(100, status.stateOfCharge)
        assertEquals(WorkMode.Ups, status.workMode)
        assertTrue(local.online.value)
        kotlinx.coroutines.delay(1_500)
        assertEquals(0, datagrams.get())
        local.close()
        battery.close()
        listener.join(1_000)
    }
}
