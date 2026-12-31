package dev.magnusv.venuslocal.server.hub.setup

import dev.magnusv.venuslocal.server.cloud.CloudActivity
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.db.DeviceRow
import dev.magnusv.venuslocal.server.hub.peer.PeerLink
import dev.magnusv.venuslocal.server.hub.setup.SetupCheck.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SetupCheckTest {
    private val now = Instant.parse("2026-11-29T12:00:00Z")
    private val activity = CloudActivity()
    private val gateway = MqttGateway(publish = { _, _ -> }, console = {}, pollSeconds = 0, clock = { now.toEpochMilli() })
    private val battery = DeviceRow("0a1b2c3de4f5", "Battery", "Venus E 3.0", null, 151, now.minusSeconds(30), null)

    private fun states(devices: List<DeviceRow> = listOf(battery)) =
        SetupCheck(activity, gateway, { devices }) { now }.run().associate { it.id to it.state }

    @Test fun `a fresh install says what's missing`() {
        val findings = SetupCheck(activity, gateway, { emptyList() }) { now }.run()
        assertEquals(
            mapOf("cloud" to State.Fail, "time" to State.Warn, "uploads" to State.Warn, "broker" to State.Fail, "history" to State.Warn),
            findings.associate { it.id to it.state },
        )
        assertTrue(findings.first { it.id == "cloud" }.detail.contains("marstekcloud.com"))
    }

    @Test fun `a working setup is all ok`() {
        activity.note("time", "192.168.0.101", "/app/neng/getDateInfoeu.php?uid=6422&aid=VNSE3-0&sv=151", emptyMap(), now.minusSeconds(120))
        activity.note("upload", "192.168.0.101", null, emptyMap(), now.minusSeconds(60))
        // The container's own health check asks for the time too; it isn't the battery.
        activity.note("time", "127.0.0.1", "/app/neng/getDateInfo.php", emptyMap(), now)
        // The battery connects to the broker, announces itself and answers a status request.
        gateway.onMessage("marstek_energy/VNSE3-0/App/abc/ctrl", "cd=01")
        gateway.onMessage("marstek_energy/VNSE3-0/device/abc/ctrl", "cd=1,cel_c=80")
        assertEquals(setOf(State.Ok), states().values.toSet())
    }

    @Test fun `a refused certificate points at Ethernet`() {
        activity.note("mqtt-log", "broker", null, mapOf("line" to "OpenSSL Error[0]: error:0A000418:SSL routines::tlsv1 alert unknown ca"), now.minusSeconds(60))
        val broker = SetupCheck(activity, gateway, { listOf(battery) }) { now }.run().first { it.id == "broker" }
        assertEquals(State.Fail, broker.state)
        assertTrue(broker.detail.contains("Wi-Fi"))
    }

    @Test fun `parts that are switched off say so`() {
        val findings = SetupCheck(null, null, { listOf(battery) }) { now }.run().associate { it.id to it.state }
        assertEquals(mapOf("cloud" to State.Off, "broker" to State.Off, "history" to State.Ok), findings)
    }

    @Test fun `the health check doesn't count as the battery`() {
        activity.note("time", "127.0.0.1", "/app/neng/getDateInfo.php", emptyMap(), now)
        val findings = SetupCheck(activity, gateway, { listOf(battery) }) { now }.run().associate { it.id to it.state }
        assertEquals(State.Fail, findings["cloud"])
        assertEquals(State.Warn, findings["time"])
    }

    @Test fun `with the battery on the other server nothing is wrong here`() {
        val role = PairRole(paired = true)
        role.peerSays(answeredMillisAgo = 0, winsTie = false)
        val link = PeerLink.Status("http://192.168.0.11:8081", true, now, "abc", null, false, 20)
        fun states(link: PeerLink.Status) = SetupCheck(activity, gateway, { listOf(battery) }, role, { link }) { now }.run().associate { it.id to it.state }
        assertEquals(
            mapOf("peer" to State.Ok, "cloud" to State.Off, "time" to State.Off, "uploads" to State.Off, "broker" to State.Off, "history" to State.Ok),
            states(link),
        )
        assertEquals(State.Warn, states(link.copy(clockAheadMillis = -9_000))["peer"])
        assertEquals(State.Fail, states(link.copy(reachable = false, problem = "No answer"))["peer"])
    }
}
