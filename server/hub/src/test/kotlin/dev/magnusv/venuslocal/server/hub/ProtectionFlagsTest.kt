package dev.magnusv.venuslocal.server.hub

import dev.magnusv.venuslocal.server.hub.alerts.ProtectionFlags
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Severity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ProtectionFlagsTest {
    private val t0 = Instant.parse("2026-12-09T15:37:15Z")
    private fun flags(ei: String, eb: String = "0") = mapOf("ei" to ei, "eb" to eb)

    /** 9 December: the grid went at 17:37, the output was cut for a minute at 17:57 and came back. */
    @Test
    fun outageWithAnOverloadTrip() {
        val p = ProtectionFlags()
        assertTrue(p.onFlags("b", "Battery", flags("0"), t0.minusSeconds(15)).isEmpty())
        val offGrid = p.onFlags("b", "Battery", flags("80"), t0).single()
        assertEquals(AlertKind.ProtectionFlags, offGrid.kind)
        assertEquals("ei 80 (was 0).", offGrid.message)

        val trip = p.onFlags("b", "Battery", flags("1200000080"), t0.plusSeconds(1236)).single()
        assertEquals(AlertKind.ProtectionTrip, trip.kind)
        assertEquals(Severity.Warning, trip.severity)
        assertEquals("ei 1200000080 (was 80), probably overload.", trip.message)
        assertEquals("12", trip.params["fault"])
        assertTrue(p.onFlags("b", "Battery", flags("1200000080"), t0.plusSeconds(1251)).isEmpty())

        val over = p.onFlags("b", "Battery", flags("80"), t0.plusSeconds(1297)).single()
        assertEquals(AlertKind.ProtectionCleared, over.kind)
        assertEquals("1200000080", over.params["was"])
    }

    @Test
    fun aStartSeededFromStoredEventsRepeatsNothing() {
        val p = ProtectionFlags()
        p.seed("b", "ei", "1200000080")
        assertTrue(p.onFlags("b", "Battery", mapOf("ei" to "1200000080"), t0).isEmpty())
        // Nothing stored: a normal first value is no event, a trip is.
        val fresh = ProtectionFlags()
        assertTrue(fresh.onFlags("b", "Battery", flags("80"), t0).isEmpty())
        assertEquals(AlertKind.ProtectionTrip, ProtectionFlags().onFlags("b", "Battery", flags("0", "4"), t0).single().kind)
    }

    @Test
    fun faultNumberIsTheDigitsBeforeTheLastEight() {
        assertEquals("12", ProtectionFlags.fault("1200000080"))
        assertEquals(null, ProtectionFlags.fault("80"))
        assertEquals(null, ProtectionFlags.fault("000000080"))
    }
}
