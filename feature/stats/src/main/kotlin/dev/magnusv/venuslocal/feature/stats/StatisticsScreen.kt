package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.StatTile
import dev.magnusv.venuslocal.core.designsystem.component.ValueRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.format.Unit as DisplayUnit
import dev.magnusv.venuslocal.core.designsystem.format.text
import dev.magnusv.venuslocal.core.designsystem.format.quantity
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.SamplePointDto
import dev.magnusv.venuslocal.core.hubapi.StatsPeriod
import dev.magnusv.venuslocal.core.model.Energy
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToLong

@Composable
internal fun StatisticsScreen(
    directory: DeviceDirectory,
    hub: HubConnection,
    deviceId: String,
    onBack: () -> Unit,
    onOpenHubSetup: () -> Unit,
) = WithDevice(directory, deviceId) { device, _ ->
    HoldConfigLink(device)
    val vm = viewModel(key = "stats-$deviceId") { StatisticsViewModel(hub, deviceId) }
    val period by vm.period.collectAsStateWithLifecycle()
    val date by vm.date.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VenusTopBar(stringResource(R.string.stats_title), onBack = onBack)
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                StatsPeriod.entries.forEachIndexed { i, p ->
                    SegmentedButton(
                        selected = p == period,
                        onClick = { vm.select(p) },
                        shape = SegmentedButtonDefaults.itemShape(i, StatsPeriod.entries.size),
                        modifier = Modifier.testTag("stats.${p.name.lowercase()}"),
                    ) { Text(stringResource(p.label())) }
                }
            }
            if (period != StatsPeriod.Total) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton({ vm.step(-1) }, Modifier.testTag("stats.previous")) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(R.string.stats_previous))
                    }
                    Text(dateTitle(period, date, locale), style = MaterialTheme.typography.titleMedium)
                    IconButton({ vm.step(1) }, enabled = period.shift(date, 1) <= LocalDate.now(), modifier = Modifier.testTag("stats.next")) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(R.string.stats_next))
                    }
                }
            }
            HubContent(state, onSetup = onOpenHubSetup, onRetry = vm::load) { data ->
                EnergyContent(period, date, data, locale)
            }
        }
    }
}

@Composable
private fun EnergyContent(period: StatsPeriod, date: LocalDate, data: StatsData, locale: Locale) {
    val zone = ZoneId.systemDefault()
    val wh = DisplayUnit.WattHour.text()
    val kwh = DisplayUnit.KiloWattHour.text()
    val format: (Double) -> Pair<String, String> = { v -> Energy(v.roundToLong()).quantity().let { it.value to if (it.unit == DisplayUnit.WattHour) wh else kwh } }
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatTile(stringResource(R.string.stats_charged), Energy(data.energy.gridInWh).quantity(), Modifier.weight(1f).fillMaxHeight(), EnergyColors.Charging)
        StatTile(stringResource(R.string.stats_delivered), Energy(data.energy.deliveredWh).quantity(), Modifier.weight(1f).fillMaxHeight(), EnergyColors.Discharging)
    }
    SectionCard(title = stringResource(R.string.stats_energy_chart)) {
        MirroredBarChart(
            energySlots(period, date, data.energy.buckets, zone, locale),
            upColor = EnergyColors.Charging,
            downColor = EnergyColors.Discharging,
            upLabel = stringResource(R.string.stats_charged),
            downLabel = stringResource(R.string.stats_delivered),
            format = format,
            modifier = Modifier.padding(16.dp),
        )
        Text(
            stringResource(R.string.stats_chart_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
    }
    val backup = data.energy.buckets.sumOf { it.backupWh }
    val grid = data.energy.buckets.sumOf { it.gridOutWh }
    if (backup + grid > 0) {
        SectionCard(title = stringResource(R.string.stats_where_title)) {
            ValueRow(stringResource(R.string.stats_to_backup), format(backup.toDouble()).let { "${it.first} ${it.second}" })
            ValueRow(stringResource(R.string.stats_to_grid), format(grid.toDouble()).let { "${it.first} ${it.second}" })
        }
    }
    data.charge?.let { samples ->
        val from = date.atStartOfDay(zone).toInstant()
        val to = date.plusDays(1).atStartOfDay(zone).toInstant()
        val ticks = timeTicks(from, to, zone, locale) + Tick(0f, "00:00") + Tick(1f, "24:00")
        val label = { i: Int -> slotTime(from, to, SLOTS_PER_DAY, i, zone, locale) }
        SectionCard(title = stringResource(R.string.stats_charge_chart)) {
            LineChart(
                series = listOf(Series(stringResource(R.string.stats_charge_chart), EnergyColors.Grid, daySlots(samples, date) { it.soc }, fill = true)),
                unit = "%",
                ticks = ticks,
                slotLabel = label,
                range = 0.0..100.0,
                decimals = 0,
                modifier = Modifier.padding(16.dp),
            )
        }
        SectionCard(title = stringResource(R.string.power_chart)) {
            LineChart(
                series = powerSeries(samples.let { s -> { pick: (SamplePointDto) -> Double? -> daySlots(s, date, pick) } }),
                unit = DisplayUnit.Watt.text(),
                ticks = ticks,
                slotLabel = label,
                decimals = 0,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

/** A day's chart points over 288 five-minute slots; missing slots stay null (gaps). */
internal fun daySlots(samples: List<SamplePointDto>, date: LocalDate, value: (SamplePointDto) -> Double?): List<Double?> {
    val zone = ZoneId.systemDefault()
    return timeSlots(samples, date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant(), SLOTS_PER_DAY, value)
}

/** Places points at their time within [from, to) split into [count] slots, so missing time shows as a gap. */
internal fun timeSlots(samples: List<SamplePointDto>, from: Instant, to: Instant, count: Int, value: (SamplePointDto) -> Double?): List<Double?> {
    val width = (to.epochSecond - from.epochSecond).toDouble() / count
    val slots = arrayOfNulls<Double>(count)
    samples.forEach { p ->
        val index = ((Instant.parse(p.ts).epochSecond - from.epochSecond) / width).toInt()
        if (index in slots.indices) slots[index] = value(p)
    }
    return slots.toList()
}

private const val SLOTS_PER_DAY = 288

private fun StatsPeriod.label() = when (this) {
    StatsPeriod.Day -> R.string.stats_day
    StatsPeriod.Month -> R.string.stats_month
    StatsPeriod.Year -> R.string.stats_year
    StatsPeriod.Total -> R.string.stats_total
}

private fun dateTitle(period: StatsPeriod, date: LocalDate, locale: Locale): String = when (period) {
    StatsPeriod.Day -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
    StatsPeriod.Month -> date.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)).replaceFirstChar { it.titlecase(locale) }
    StatsPeriod.Year -> date.year.toString()
    StatsPeriod.Total -> ""
}
