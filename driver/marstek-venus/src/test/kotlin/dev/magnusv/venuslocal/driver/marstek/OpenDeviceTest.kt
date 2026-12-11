package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Opening a device starts background work from its constructor. On a multi-threaded dispatcher
 * (the home server) that work can run before the constructor finishes, so every property it touches
 * must be initialised first. This catches regressions of that kind.
 */
class OpenDeviceTest {
    private val noNetwork = object : LocalNetwork {
        override fun localIpv4(): String? = null
        override fun prefixLength(): Int? = null
    }

    @Test
    fun opensWithoutBluetoothOnAMultiThreadedDispatcher() {
        val failures = CopyOnWriteArrayList<Throwable>()
        repeat(20) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> failures += e })
            val identity = DeviceIdentity(
                id = "test$it",
                driverId = VenusDriverConstants.DRIVER_ID,
                model = "Venus E 3.0",
                name = "Test",
                addresses = DeviceAddresses(host = "127.0.0.1", port = 39999, bluetooth = "AA:BB:CC:DD:EE:FF"),
                properties = mapOf(VenusDriverConstants.PROP_MODEL to VenusModel.VenusE3.name),
            )
            val device = MarstekVenusDriver().open(identity, DriverEnvironment(scope, ble = null, network = noNetwork))
            assertNotNull(device.capabilities.value)
            Thread.sleep(50)
            device.close()
            scope.cancel()
        }
        assertEquals(emptyList<Throwable>(), failures)
    }
}
