package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

class CloudActivityTest {
    private val t0 = Instant.parse("2026-11-29T21:00:00Z")

    @Test fun `each battery's calls, its identity from the time request, and their rhythm`() {
        val activity = CloudActivity()
        for (i in 0..5) {
            activity.note("time", "192.168.0.101", "/app/neng/getDateInfoeu.php?uid=123456789012345678901234&fcv=202512040647&aid=VNSE3-0&sv=148&sbv=114", emptyMap(), t0.plusSeconds(i * 600L))
            activity.note("api", "192.168.0.101", "/prod/api/v1/setVenusDReporting?v=x", emptyMap(), t0.plusSeconds(i * 600L + 5))
        }
        activity.note("time", "127.0.0.1", "/app/neng/getDateInfo.php", emptyMap(), t0.plusSeconds(4000))
        val battery = activity.callers().single()
        assertEquals("192.168.0.101", battery.address)
        assertEquals("123456789012345678901234", battery.cloudId)
        assertEquals("VNSE3-0", battery.modelCode)
        assertEquals(148, battery.firmware)
        assertEquals(Duration.ofMinutes(10), battery.every("time"))
        assertEquals(t0.plusSeconds(3005), battery.last("api"))
        assertNull(battery.every("upload"))
        assertEquals(t0.plusSeconds(3000) to "192.168.0.101", activity.lastSeen("time"))
    }

    @Test fun `after a restart the activity comes back from the logs`() {
        val dir = java.nio.file.Files.createTempDirectory("telemetry")
        val log = TelemetryLog(dir)
        val path = "/app/neng/getDateInfoeu.php?uid=123456789012345678901234&aid=VNSE3-0&sv=148"
        log.record("time", "192.168.0.101", HttpRequest("GET", path, mapOf("host" to "eu.hamedata.com"), ByteArray(0)))
        log.record("time", "127.0.0.1", HttpRequest("GET", "/app/neng/getDateInfo.php", emptyMap(), ByteArray(0)))
        val restarted = TelemetryLog(dir)
        restarted.replayActivity()
        val battery = restarted.activity.callers().single()
        assertEquals("192.168.0.101", battery.address)
        assertEquals(148, battery.firmware)
        assertEquals("123456789012345678901234", battery.cloudId)
    }
}
