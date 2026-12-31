package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.driver.DeviceStorage
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.device.driver.MqttReading
import dev.magnusv.venuslocal.core.device.driver.MqttReply
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.driver.marstek.openapi.EsStatusDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

/** Opening the app shows the hub's last reading until it answers, not an old one from the battery's local API. */
class LastHubReadingTest {
    private val storage = DeviceStorage.InMemory()
    private val bypass = javaClass.getResource("/mqtt/cd1-venus-e3-fw148.txt")!!.readText().lines().first { it.startsWith("cd=1,") }
    private val at = Instant.now().minus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS)

    private class Relay(val answer: suspend () -> MqttReading?) : MqttRelay {
        override suspend fun status(deviceKey: String) = answer()
        override suspend fun send(deviceKey: String, payload: String) = MqttReply(null, null)
    }

    private fun session(relay: MqttRelay, until: (BatteryStatus) -> Boolean, check: (VenusDevice, BatteryStatus) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val network = object : LocalNetwork {
            override fun localIpv4(): String? = null
            override fun prefixLength(): Int? = null
        }
        val identity = DeviceIdentity(
            id = "aabbccddeeff", driverId = VenusDriverConstants.DRIVER_ID, model = "Venus E 3.0", name = "Test",
            addresses = DeviceAddresses(bluetooth = "AA:BB:CC:DD:EE:FF"),
            properties = mapOf(VenusDriverConstants.PROP_MODEL to VenusModel.VenusE3.name),
        )
        val device = MarstekVenusDriver().open(identity, DriverEnvironment(scope, ble = null, network = network, storage = storage, mqtt = relay)) as VenusDevice
        try {
            check(device, withTimeout(5_000) { device.status.first { it != null && until(it) }!! })
        } finally {
            device.close()
            scope.cancel()
        }
    }

    private fun oldLocalReading() {
        val old = WifiSnapshot(EsStatusDto(soc = 60, ongridPower = 300, offgridPower = 0), readAt = at.minus(20, ChronoUnit.DAYS).toEpochMilli())
        storage.put("aabbccddeeff", "wifi-snapshot", Json.encodeToString(old))
    }

    @Test
    fun `the hub's last reading is shown before it answers again`() {
        oldLocalReading()
        session(Relay { MqttReading(bypass, at, online = true) }, { it.activity == BatteryActivity.Bypass }) { _, _ ->
            val deadline = System.currentTimeMillis() + 5_000
            while (storage.get("aabbccddeeff", "hub-reading") == null && System.currentTimeMillis() < deadline) Thread.sleep(10)
        }
        // The first status of the next session, with the hub still silent.
        session(Relay { awaitCancellation() }, { true }) { device, status ->
            assertEquals(BatteryActivity.Bypass, status.activity)
            assertEquals(at, status.timestamp)
            assertFalse(device.remoteControl.value)
        }
    }

    @Test
    fun `a broken saved reading is ignored`() {
        oldLocalReading()
        storage.put("aabbccddeeff", "hub-reading", "nonsense")
        session(Relay { awaitCancellation() }, { true }) { _, status -> assertEquals(60, status.stateOfCharge) }
    }
}
