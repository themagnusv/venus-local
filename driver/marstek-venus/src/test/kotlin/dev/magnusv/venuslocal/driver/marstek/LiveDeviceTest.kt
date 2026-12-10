package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.device.link.BleAdvertisement
import dev.magnusv.venuslocal.core.device.link.BleConnector
import dev.magnusv.venuslocal.core.device.link.BleLink
import dev.magnusv.venuslocal.core.device.link.GattProfile
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.DatagramSocket
import java.net.InetAddress

/**
 * Talks to a real battery on the LAN. Read-only. Skipped unless `VENUS_LIVE=1`.
 * Run: `VENUS_LIVE=1 ./gradlew :driver:marstek-venus:test --tests '*LiveDeviceTest*' -i`
 */
class LiveDeviceTest {
    private val noBluetooth = object : BleConnector {
        override suspend fun connect(address: String, profile: GattProfile): BleLink =
            throw LinkException(LinkProblem.RadioOff)
        override fun scan(namePrefixes: List<String>): Flow<BleAdvertisement> = emptyFlow()
    }

    private val lan = object : LocalNetwork {
        override fun localIpv4(): String = DatagramSocket().use {
            it.connect(InetAddress.getByName("192.168.0.1"), 9); it.localAddress.hostAddress
        }
        override fun prefixLength() = 24
    }

    @Test
    fun discoverAndRead() = runBlocking {
        assumeTrue(System.getenv("VENUS_LIVE") == "1")
        val env = DriverEnvironment(this, noBluetooth, lan, log = { println("log: $it") })
        val driver = MarstekVenusDriver()

        val found = withTimeout(15_000) { driver.discover(env).toList() }
        println("discovered: $found")
        val identity = found.first { it.addresses.host != null }

        val device = driver.open(identity, env)
        val status = withTimeout(15_000) { device.status.filterNotNull().first { it.storedEnergy != null } }
        println("status: $status")
        val caps = device.capabilities.value
        println("features: ${caps.features.map { it::class.simpleName }}")
        println("settings: ${caps.settings.map { "${it.id}(readable=${it.readable})" }}")
        device.close()
    }
}
