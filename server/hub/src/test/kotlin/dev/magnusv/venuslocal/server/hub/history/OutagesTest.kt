package dev.magnusv.venuslocal.server.hub.history

import dev.magnusv.venuslocal.server.hub.db.ActivityRow
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class OutagesTest {
    private val t0 = Instant.parse("2026-11-30T00:00:00Z")
    private fun at(minutes: Long) = t0.plusSeconds(minutes * 60)
    private fun row(minutes: Long, activity: String?, gap: Boolean = false) = ActivityRow(at(minutes), activity, gap)

    @Test
    fun anOutageLastsThroughTheReserveAndEndsWithCharging() {
        val rows = listOf(row(0, "Bypass"), row(130, "Backup"), row(290, "Standby"), row(340, "Charging"), row(600, "Bypass"))
        assertEquals(listOf(Outage(at(130), at(340), toKnown = true)), Outages.from(rows, at(601)))
    }

    @Test
    fun aFlickerIsNotTwoOutages() {
        val rows = listOf(row(0, "Backup"), row(30, "Charging"), row(31, "Backup"), row(60, "Charging"))
        assertEquals(listOf(Outage(at(0), at(60), toKnown = true)), Outages.from(rows, at(61)))
    }

    @Test
    fun aGapEndsAnOutageWithAnUnknownEnd() {
        val rows = listOf(row(0, "Backup"), row(40, "Backup"), row(200, "Charging", gap = true))
        assertEquals(listOf(Outage(at(0), at(40), toKnown = false)), Outages.from(rows, at(201)))
    }

    @Test
    fun stillGoingOnOnlyWhileTheReadingsAreFresh() {
        val rows = listOf(row(0, "Bypass"), row(10, "Backup"), row(100, "Backup"))
        assertEquals(listOf(Outage(at(10), null, toKnown = true)), Outages.from(rows, at(102)))
        assertEquals(listOf(Outage(at(10), at(100), toKnown = false)), Outages.from(rows, at(200)))
    }

    @Test
    fun readingsWithoutActivityChangeNothing() {
        val rows = listOf(row(0, null), row(10, "Backup"), row(20, null), row(30, "Charging"))
        assertEquals(listOf(Outage(at(10), at(30), toKnown = true)), Outages.from(rows, at(31)))
    }
}
