package dev.magnusv.venuslocal.feature.stats

import dev.magnusv.venuslocal.core.hubapi.EnergyBucketDto
import dev.magnusv.venuslocal.core.hubapi.StatsPeriod
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Lays the hub's buckets onto a full calendar grid (24 hours, every day of the month, 12 months), so
 * empty periods show as gaps instead of disappearing. Total uses one slot per year present.
 */
internal fun energySlots(period: StatsPeriod, date: LocalDate, buckets: List<EnergyBucketDto>, zone: ZoneId, locale: Locale): List<BarSlot> {
    val local = buckets.map { Instant.parse(it.start).atZone(zone) to it }
    fun up(b: EnergyBucketDto) = b.gridInWh.toDouble()
    fun down(b: EnergyBucketDto) = (b.gridOutWh + b.backupWh).toDouble()
    return when (period) {
        StatsPeriod.Day -> (0 until 24).map { h ->
            val b = local.filter { (t, _) -> t.hour == h }.map { it.second }
            BarSlot("%02d:00".format(h), b.sumOf(::up), b.sumOf(::down), "%02d:00–%02d:00".format(h, h + 1))
        }
        StatsPeriod.Month -> (1..YearMonth.from(date).lengthOfMonth()).map { d ->
            val b = local.filter { (t, _) -> t.dayOfMonth == d }.map { it.second }
            BarSlot(d.toString(), b.sumOf(::up), b.sumOf(::down), date.withDayOfMonth(d).format(DateTimeFormatter.ofPattern("d MMMM, EEEE", locale)))
        }
        StatsPeriod.Year -> (1..12).map { m ->
            val b = local.filter { (t, _) -> t.monthValue == m }.map { it.second }
            BarSlot(
                java.time.Month.of(m).getDisplayName(TextStyle.SHORT_STANDALONE, locale), b.sumOf(::up), b.sumOf(::down),
                "${java.time.Month.of(m).getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }} ${date.year}",
            )
        }
        StatsPeriod.Total -> local.groupBy({ it.first.year }, { it.second }).toSortedMap().map { (year, b) ->
            BarSlot(year.toString(), b.sumOf(::up), b.sumOf(::down))
        }
    }
}

/** The period one step before or after [date]. */
internal fun StatsPeriod.shift(date: LocalDate, steps: Long): LocalDate = when (this) {
    StatsPeriod.Day -> date.plusDays(steps)
    StatsPeriod.Month -> date.plusMonths(steps)
    StatsPeriod.Year -> date.plusYears(steps)
    StatsPeriod.Total -> date
}
