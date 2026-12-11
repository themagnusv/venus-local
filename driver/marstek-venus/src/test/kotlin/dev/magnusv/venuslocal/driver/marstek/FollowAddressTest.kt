package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A battery that DHCP moved while the app was closed: the stored address is silent, the battery
 * answers elsewhere on the same network. Uses loopback addresses (all of 127.0.0.0/8 on Linux).
 */
class FollowAddressTest {
    private val lan = object : LocalNetwork {
        override fun localIpv4() = "127.0.0.1"
        override fun prefixLength() = 24
    }

    @Test
    fun findsAMovedBatteryWithinSecondsOfOpening() {
        val battery = DatagramSocket(0, InetAddress.getByName("127.0.0.5"))
        val port = battery.localPort
        thread(isDaemon = true) { answer(battery) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val log = CopyOnWriteArrayList<String>()
        try {
            val identity = DeviceIdentity(
                id = "0a1b2c3de4f5",
                driverId = VenusDriverConstants.DRIVER_ID,
                model = "Venus E 3.0",
                name = "Test",
                addresses = DeviceAddresses(host = "127.0.0.9", port = port),
                properties = mapOf(VenusDriverConstants.PROP_MODEL to VenusModel.VenusE3.name),
            )
            val device = MarstekVenusDriver().open(identity, DriverEnvironment(scope, ble = null, network = lan, log = { log += "${System.currentTimeMillis() % 100000} $it" }))
            val started = System.currentTimeMillis()
            runBlocking { withTimeout(20_000) { device.online.first { it } } }
            val took = System.currentTimeMillis() - started
            assertTrue("moved: $log", log.any { "moved from 127.0.0.9 to 127.0.0.5" in it })
            // One failed read of the old address (3 x 1.5 s), a quick sweep and a read at the new one.
            assertTrue("online after $took ms: $log", took < 8_000)
            device.close()
        } finally {
            scope.cancel()
            battery.close()
        }
    }

    private fun answer(socket: DatagramSocket) {
        val buffer = ByteArray(2048)
        while (!socket.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            runCatching { socket.receive(packet) }.getOrNull() ?: return
            val request = String(packet.data, 0, packet.length)
            val id = Regex("\"id\"\\s*:\\s*(\\d+)").find(request)?.groupValues?.get(1) ?: "0"
            val result = when {
                "Marstek.GetDevice" in request ->
                    """{"device":"VenusE 3.0","ver":151,"ble_mac":"0a1b2c3de4f5","wifi_mac":"0a1b2c3d4e50","ip":"127.0.0.5"}"""
                "ES.GetStatus" in request -> """{"id":0,"bat_soc":100,"bat_cap":5120,"pv_power":0,"ongrid_power":0,"offgrid_power":0}"""
                "ES.GetMode" in request -> """{"id":0,"mode":"Manual","ongrid_power":0,"offgrid_power":0,"bat_soc":100}"""
                else -> null
            }
            val reply = if (result != null) """{"id":$id,"src":"VNSE3-0-0a1b2c3de4f5","result":$result}"""
            else """{"id":$id,"error":{"code":-32601,"message":"Method not found"}}"""
            val bytes = reply.toByteArray()
            runCatching { socket.send(DatagramPacket(bytes, bytes.size, packet.address, packet.port)) }
        }
    }
}
