package dev.magnusv.venuslocal.server.hub.status

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.time.Duration
import java.time.Instant

class ServerLifeTest {
    private val dir = Files.createTempDirectory("life")
    private var now = Instant.parse("2026-11-30T00:00:00Z")
    private fun life() = ServerLife(dir) { now }

    @Test fun `a clean stop and a crash are told apart, and availability follows`() {
        life().apply { start(); now = now.plusSeconds(3600); stop() }
        now = now.plusSeconds(60)
        val second = life().apply { start() }
        assertEquals(listOf(ServerLife.Outage(Instant.parse("2026-11-30T01:00:00Z"), now, clean = true)), second.outages())

        // No clean stop this time: the last heartbeat (written at start) is when it went down.
        val crashedAt = now
        now = now.plusSeconds(600)
        val third = life().apply { start() }
        assertEquals(ServerLife.Outage(crashedAt, now, clean = false), third.outages().first())
        assertEquals(Instant.parse("2026-11-30T00:00:00Z"), third.recordedSince)
        // 11 min down of 1 h 11 min recorded.
        assertEquals(1 - 660.0 / 4260, third.availability(Duration.ofDays(7)), 1e-6)
    }
}
