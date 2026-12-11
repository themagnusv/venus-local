package dev.magnusv.venuslocal.server.hub.devices

import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.driver.marstek.MarstekVenusDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceHostTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun close() = scope.cancel()

    @Test fun `a hosted battery sends nothing until a change is asked for`() = runBlocking {
        val relay = FakeRelay()
        val host = DeviceHost(MarstekVenusDriver(), relay, { listOf(FakeRelay.BATTERY) }, scope)
        host.start()
        val hosted = withTimeout(5_000) {
            while (host.devices.value.isEmpty()) delay(20)
            host.devices.value.getValue("0a1b2c3de4f5")
        }
        withTimeout(5_000) { while (hosted.device.capabilities.value.get<WorkModeControl>() == null) delay(20) }
        delay(6_000) // more than one of the driver's refresh rounds
        assertEquals(emptyList<String>(), relay.sent)

        val led = hosted.device.capabilities.value.setting(SettingId.LedLight)!!
        assertEquals(true, led.value.value)
        assertTrue(hosted.changes.submit(Change.SetToggle(SettingId.LedLight, false)).await().isSuccess)
        assertEquals(listOf("cd=59,led=0"), relay.sent)
    }
}
