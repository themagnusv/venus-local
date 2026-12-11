package dev.magnusv.venuslocal.feature.stats

import dev.magnusv.venuslocal.core.hubapi.EnergyBucketDto
import dev.magnusv.venuslocal.core.hubapi.StatsPeriod
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class StatsSlotsTest {
    private val kyiv = ZoneId.of("Europe/Kyiv")

    @Test
    fun dayHasAllHoursInLocalTime() {
        // 10:00 UTC is 12:00 in Kyiv (UTC+2 in November).
        val slots = energySlots(StatsPeriod.Day, LocalDate.of(2026, 11, 14), listOf(EnergyBucketDto("2026-11-14T10:00:00Z", 500, 20, 30)), kyiv, Locale.UK)
        assertEquals(24, slots.size)
        assertEquals(BarSlot("12:00", 500.0, 50.0, "12:00–13:00"), slots[12])
        assertEquals(0.0, slots[11].up, 0.0)
    }

    @Test
    fun monthHasEveryDay() {
        val slots = energySlots(StatsPeriod.Month, LocalDate.of(2026, 2, 10), listOf(EnergyBucketDto("2026-02-27T22:00:00Z", 100, 0, 0)), kyiv, Locale.UK)
        assertEquals(28, slots.size)
        // 22:00 UTC on the 27th is midnight on the 28th in Kyiv.
        assertEquals(100.0, slots[27].up, 0.0)
    }

    @Test
    fun totalHasOneSlotPerYear() {
        val slots = energySlots(
            StatsPeriod.Total, LocalDate.of(2026, 11, 14),
            listOf(EnergyBucketDto("2025-12-31T22:00:00Z", 1, 0, 0), EnergyBucketDto("2024-12-31T22:00:00Z", 2, 0, 0)), kyiv, Locale.UK,
        )
        assertEquals(listOf("2025", "2026"), slots.map { it.label })
    }

    @Test
    fun steppingStaysOnTheCalendar() {
        assertEquals(LocalDate.of(2026, 2, 28), StatsPeriod.Month.shift(LocalDate.of(2026, 3, 31), -1))
        assertEquals(LocalDate.of(2026, 11, 14), StatsPeriod.Total.shift(LocalDate.of(2026, 11, 14), -1))
    }
}
