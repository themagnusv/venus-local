package dev.magnusv.venuslocal.feature.stats

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class ChartScaleTest {
    @Test
    fun ticksAreRoundAndCoverTheData() {
        assertEquals(listOf(-1500.0, -1000.0, -500.0, 0.0, 500.0, 1000.0), niceTicks(-1010.0, 990.0))
        assertEquals(listOf(0.0, 20.0, 40.0, 60.0, 80.0, 100.0), niceTicks(0.0, 100.0))
    }

    @Test
    fun flatDataStillGetsARange() {
        val ticks = niceTicks(3380.0, 3380.0)
        assert(ticks.first() < 3380.0 && ticks.last() > 3380.0)
    }

    @Test
    fun decimalsFollowTheStep() {
        assertEquals(0, decimalsFor(listOf(0.0, 500.0)))
        assertEquals(1, decimalsFor(listOf(23.5, 24.0)))
        assertEquals(2, decimalsFor(listOf(3.35, 3.4)))
        assertEquals(1, decimalsFor(listOf(50.0, 52.5)))
    }

    @Test
    fun dayTicksSitOnRoundHours() {
        val utc = ZoneId.of("UTC")
        val ticks = timeTicks(Instant.parse("2026-11-21T01:34:00Z"), Instant.parse("2026-11-22T01:34:00Z"), utc, Locale.UK)
        assertEquals(listOf("06:00", "12:00", "18:00", "00:00"), ticks.map { it.label })
    }

    @Test
    fun weekTicksAreMidnights() {
        val utc = ZoneId.of("UTC")
        val ticks = timeTicks(Instant.parse("2026-11-15T10:00:00Z"), Instant.parse("2026-11-22T10:00:00Z"), utc, Locale.UK)
        assertEquals(7, ticks.size)
        assertEquals("Mon", ticks.first().label)
    }
}
