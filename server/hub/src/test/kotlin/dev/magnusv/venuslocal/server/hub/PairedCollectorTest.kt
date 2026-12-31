package dev.magnusv.venuslocal.server.hub

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.driver.DeviceDriver
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.alerts.AlertRules
import dev.magnusv.venuslocal.server.hub.db.SqliteHistoryRepository
import dev.magnusv.venuslocal.server.hub.devices.FakeRelay
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** One of two servers: what it asks of the batteries, and what it reports when it takes over. */
class PairedCollectorTest {
    private val id = "0a1b2c3de4f5"
    private val topic = "marstek_energy/VNSE3-0/App/a1B2c3D4e5F6g7H8i9J0k1L2/ctrl"
    private val repo = SqliteHistoryRepository("jdbc:sqlite:${Files.createTempDirectory("history").resolve("history.db")}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val role = PairRole(paired = true)
    private val sent = CopyOnWriteArrayList<String>()
    private val alerts = CopyOnWriteArrayList<Alert>()
    private val gateway = MqttGateway({ _, p -> sent += p }, {}, pollSeconds = 0, role = role)

    /** Counts every use of the battery's local API. */
    private val driver = object : DeviceDriver {
        val asked = CopyOnWriteArrayList<String>()
        override val id = "fake"
        override val displayName = "Fake"
        override fun discover(environment: DriverEnvironment): Flow<DeviceIdentity> = flow { asked += "search" }
        override suspend fun probe(host: String, environment: DriverEnvironment): DeviceIdentity? = null.also { asked += host }
        override fun open(identity: DeviceIdentity, environment: DriverEnvironment): Device = error("not over the local API")
    }

    private fun config() = HubConfig.fromEnvironment(
        mapOf(
            "LAN_SUBNET" to "192.168.0.0/24", "BATTERIES" to "192.168.0.101", "HUB_LOCAL_API" to "1", "MQTT_BROKER" to "tcp://mqtt:1883",
            "PEER_URL" to "http://192.168.0.11:8081", "PEER_SECRET" to "0123456789abcdef",
        ),
    )!!

    private fun start() = HubCollector(config(), driver, repo, AlertRules(config().alerts), { alerts += it }, scope, {}, gateway, role = role).start()

    @After fun stop() = scope.cancel()

    @Test fun `an empty second server never searches the network`() {
        role.peerSays(1_000, winsTie = false)
        start()
        Thread.sleep(1_500)
        assertEquals(emptyList<String>(), driver.asked)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun `taking over repeats nothing that is already reported and closes what is over`() {
        val t0 = Instant.now().minusSeconds(3600)
        repo.upsertDevice(id, "Garage", "Venus E 3.0", "192.168.0.101", 148)
        // The other server reported: the grid is gone, the charge is low, and at the end the battery was out of reach.
        for (kind in listOf(AlertKind.GridLost, AlertKind.LowBattery, AlertKind.Offline)) repo.insertEvent(id, t0, kind.name, "warning", kind.name, "", mapOf("name" to "Garage"))
        gateway.onMessage(topic, MqttGateway.POLL)
        // Off-grid, on the backup socket, at 12 %.
        val status = FakeRelay.STATUS.replace("cel_c=80", "cel_c=12").replace("grd_t=1", "grd_t=4").replace("grd_f=0", "grd_f=900")
        gateway.onMessage(topic.replace("/App/", "/device/"), status)
        start()
        Thread.sleep(2_000)
        assertEquals(1, repo.samplesFrom(id, Instant.EPOCH, 10).size)
        assertEquals(listOf(AlertKind.BackOnline), alerts.map { it.kind })
        assertEquals(emptyList<String>(), driver.asked)
    }

    @Test fun `the second server needs an address, a real secret and the broker`() {
        val good = mapOf("PEER_URL" to "http://192.168.0.11:8081/", "PEER_SECRET" to "0123456789abcdef", "MQTT_BROKER" to "tcp://mqtt:1883")
        assertEquals("http://192.168.0.11:8081", HubConfig.fromEnvironment(good)!!.peer!!.url)
        assertEquals(8081, HubConfig.fromEnvironment(good)!!.sharedPort)
        assertEquals(8080, HubConfig.fromEnvironment(emptyMap())!!.sharedPort)
        assertEquals(null, HubConfig.fromEnvironment(mapOf("PEER_URL" to "", "PEER_SECRET" to ""))!!.peer)
        for (bad in listOf(good - "PEER_SECRET", good - "PEER_URL", good - "MQTT_BROKER", good + ("PEER_SECRET" to "short"), good + ("PEER_URL" to "192.168.0.11"))) {
            assertThrows(IllegalArgumentException::class.java) { HubConfig.fromEnvironment(bad) }
        }
        assertTrue("0123456789abcdef" !in HubConfig.fromEnvironment(good).toString())
    }
}
