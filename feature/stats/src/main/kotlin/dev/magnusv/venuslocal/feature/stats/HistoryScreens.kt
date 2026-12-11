package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.StatTile
import dev.magnusv.venuslocal.core.designsystem.component.ValueRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.format.Quantity
import dev.magnusv.venuslocal.core.designsystem.format.Unit as DisplayUnit
import dev.magnusv.venuslocal.core.designsystem.format.text
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.hubapi.BmsDto
import dev.magnusv.venuslocal.core.hubapi.HubClient
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.SamplePointDto
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Context a history screen's content draws with: the window, its axis ticks and tooltip times. */
internal class ChartFrame(val from: Instant, val to: Instant, val points: Int, val zone: ZoneId, val locale: Locale) {
    val ticks: List<Tick> = timeTicks(from, to, zone, locale)
    val slotLabel: (Int) -> String = { slotTime(from, to, points, it, zone, locale) }
}

/**
 * Shared frame of the range-based history screens: top bar, range chips, and the hub's loading and
 * error states; [content] gets the loaded window.
 */
@Composable
internal fun <T> HistoryScreen(
    directory: DeviceDirectory,
    hub: HubConnection,
    deviceId: String,
    key: String,
    title: String,
    onBack: () -> Unit,
    onOpenHubSetup: () -> Unit,
    ranges: List<HistoryRange> = HistoryRange.entries,
    fetch: suspend HubClient.(from: Instant, to: Instant, points: Int) -> T,
    content: @Composable ColumnScope.(ChartFrame, T) -> Unit,
) = WithDevice(directory, deviceId) { device, _ ->
    HoldConfigLink(device)
    val vm = viewModel(key = "$key-$deviceId") { HistoryViewModel(hub, fetch = fetch) }
    val range by vm.range.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(title, onBack = onBack) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            RangeChips(range, vm::select, ranges)
            HubContent(state, onSetup = onOpenHubSetup, onRetry = vm::load) { window ->
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    content(ChartFrame(window.from, window.to, window.points, ZoneId.systemDefault(), locale), window.data)
                }
            }
        }
    }
}

/** Points placed at their time in the frame, so gaps in the record stay gaps. */
internal fun ChartFrame.slots(samples: List<SamplePointDto>, value: (SamplePointDto) -> Double?) = timeSlots(samples, from, to, points, value)

internal fun ChartFrame.bmsSlots(readings: List<BmsDto>, value: (BmsDto) -> Double?): List<Double?> {
    val width = (to.epochSecond - from.epochSecond).toDouble() / points
    val slots = arrayOfNulls<Double>(points)
    readings.forEach { r ->
        val index = ((Instant.parse(r.ts).epochSecond - from.epochSecond) / width).toInt()
        if (index in slots.indices) slots[index] = value(r)
    }
    // BMS readings come every 5 minutes; on a day chart that leaves empty slots between them, so
    // join readings up to 15 minutes apart instead of drawing dots.
    val bridge = (Duration.ofMinutes(15).seconds / width).toInt()
    var last = -1
    for (i in slots.indices) {
        if (slots[i] == null) continue
        if (last >= 0 && i - last in 2..bridge) for (k in last + 1 until i) slots[k] = slots[last]!! + (slots[i]!! - slots[last]!!) * (k - last) / (i - last)
        last = i
    }
    return slots.toList()
}

@Composable
internal fun powerSeries(values: ((SamplePointDto) -> Double?) -> List<Double?>): List<Series> = listOf(
    Series(stringResource(R.string.power_battery), EnergyColors.Charging, values { it.batteryW }),
    Series(stringResource(R.string.power_grid), EnergyColors.Grid, values { it.gridW }),
    Series(stringResource(R.string.power_backup), EnergyColors.Backup, values { it.backupW }),
)

@Composable
internal fun PowerScreen(directory: DeviceDirectory, hub: HubConnection, deviceId: String, onBack: () -> Unit, onOpenHubSetup: () -> Unit) =
    HistoryScreen(
        directory, hub, deviceId, "power", stringResource(R.string.page_power), onBack, onOpenHubSetup,
        fetch = { from, to, points -> samples(deviceId, from, to, points) },
    ) { frame, samples ->
        if (samples.isEmpty()) return@HistoryScreen Empty()
        val watt = DisplayUnit.Watt.text()
        val soc = samples.mapNotNull { it.soc }
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(stringResource(R.string.power_lowest_charge), soc.minOrNull()?.let { Quantity(formatNumber(it, 0), DisplayUnit.Percent) }, Modifier.weight(1f).fillMaxHeight(), EnergyColors.Discharging)
            StatTile(stringResource(R.string.power_highest_charge), soc.maxOrNull()?.let { Quantity(formatNumber(it, 0), DisplayUnit.Percent) }, Modifier.weight(1f).fillMaxHeight(), EnergyColors.Charging)
        }
        SectionCard(title = stringResource(R.string.stats_charge_chart)) {
            LineChart(
                listOf(Series(stringResource(R.string.stats_charge_chart), EnergyColors.Grid, frame.slots(samples) { it.soc }, fill = true)),
                unit = "%", ticks = frame.ticks, slotLabel = frame.slotLabel, range = 0.0..100.0, decimals = 0,
                modifier = Modifier.padding(16.dp),
            )
        }
        SectionCard(title = stringResource(R.string.power_chart)) {
            LineChart(
                powerSeries { pick -> frame.slots(samples, pick) },
                unit = watt, ticks = frame.ticks, slotLabel = frame.slotLabel, decimals = 0,
                modifier = Modifier.padding(16.dp),
            )
            Text(
                stringResource(R.string.power_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
        SectionCard {
            samples.mapNotNull { it.batteryW }.takeIf { it.isNotEmpty() }?.let { b ->
                ValueRow(stringResource(R.string.power_peak_charge), "${formatNumber(b.max().coerceAtLeast(0.0), 0)} $watt")
                ValueRow(stringResource(R.string.power_peak_discharge), "${formatNumber((-b.min()).coerceAtLeast(0.0), 0)} $watt")
            }
            samples.mapNotNull { it.backupW }.takeIf { it.isNotEmpty() }?.let { b ->
                ValueRow(stringResource(R.string.power_backup_average), "${formatNumber(b.average(), 0)} $watt")
            }
        }
    }

internal data class TemperatureData(val samples: List<SamplePointDto>, val bms: List<BmsDto>, val latest: BmsDto?)

@Composable
internal fun TemperatureScreen(directory: DeviceDirectory, hub: HubConnection, deviceId: String, onBack: () -> Unit, onOpenHubSetup: () -> Unit) =
    HistoryScreen(
        directory, hub, deviceId, "temperature", stringResource(R.string.page_temperature), onBack, onOpenHubSetup,
        fetch = { from, to, points ->
            TemperatureData(
                samples(deviceId, from, to, points),
                runCatching { bms(deviceId, from, to, points) }.getOrDefault(emptyList()),
                runCatching { bmsLatest(deviceId) }.getOrNull(),
            )
        },
    ) { frame, data ->
        val celsius = DisplayUnit.Celsius.text()
        val battery = frame.slots(data.samples) { it.temperatureC }
        if (battery.all { it == null } && data.bms.isEmpty()) return@HistoryScreen Empty()
        data.latest?.let { now ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile(stringResource(R.string.temp_cells), (now.cellTempsC.maxOrNull() ?: now.bmsTempC)?.let { Quantity(formatNumber(it, 1), DisplayUnit.Celsius) }, Modifier.weight(1f).fillMaxHeight(), EnergyColors.Discharging)
                StatTile(stringResource(R.string.temp_mosfet), now.mosfetTempC?.let { Quantity(formatNumber(it, 1), DisplayUnit.Celsius) }, Modifier.weight(1f).fillMaxHeight(), EnergyColors.Backup)
            }
        }
        val series = buildList {
            add(Series(stringResource(R.string.temp_battery), EnergyColors.Discharging, battery, fill = true))
            if (data.bms.any { it.mosfetTempC != null }) add(Series(stringResource(R.string.temp_mosfet), EnergyColors.Backup, frame.bmsSlots(data.bms) { it.mosfetTempC }))
            if (data.bms.any { it.bmsTempC != null }) add(Series(stringResource(R.string.temp_bms), EnergyColors.Grid, frame.bmsSlots(data.bms) { it.bmsTempC }))
        }
        SectionCard(title = stringResource(R.string.temp_chart)) {
            LineChart(series, unit = celsius, ticks = frame.ticks, slotLabel = frame.slotLabel, modifier = Modifier.padding(16.dp))
        }
        val known = data.samples.mapNotNull { it.temperatureC }
        if (known.isNotEmpty()) {
            SectionCard {
                ValueRow(stringResource(R.string.temp_lowest), "${formatNumber(known.min(), 1)} $celsius")
                ValueRow(stringResource(R.string.temp_average), "${formatNumber(known.average(), 1)} $celsius")
                ValueRow(stringResource(R.string.temp_highest), "${formatNumber(known.max(), 1)} $celsius")
            }
        }
        data.latest?.takeIf { it.cellTempsC.isNotEmpty() }?.let { now ->
            SectionCard(title = stringResource(R.string.temp_sensors)) {
                now.cellTempsC.forEachIndexed { i, t -> ValueRow(stringResource(R.string.temp_sensor, i + 1), "${formatNumber(t, 1)} $celsius") }
                now.bmsTempC?.let { ValueRow(stringResource(R.string.temp_bms), "${formatNumber(it, 1)} $celsius") }
                now.mosfetTempC?.let { ValueRow(stringResource(R.string.temp_mosfet), "${formatNumber(it, 1)} $celsius") }
            }
        }
        Text(stringResource(R.string.temp_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
internal fun SignalScreen(directory: DeviceDirectory, hub: HubConnection, deviceId: String, onBack: () -> Unit, onOpenHubSetup: () -> Unit) =
    HistoryScreen(
        directory, hub, deviceId, "signal", stringResource(R.string.signal_title), onBack, onOpenHubSetup,
        fetch = { from, to, points -> samples(deviceId, from, to, points) },
    ) { frame, samples ->
        val known = samples.mapNotNull { it.wifiRssi }
        if (known.isEmpty()) {
            Text(stringResource(R.string.signal_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@HistoryScreen
        }
        val dbm = DisplayUnit.Dbm.text()
        SectionCard {
            LineChart(
                listOf(Series(stringResource(R.string.signal_title), EnergyColors.Grid, frame.slots(samples) { it.wifiRssi }, fill = true)),
                unit = dbm, ticks = frame.ticks, slotLabel = frame.slotLabel, range = -95.0..-30.0, decimals = 0,
                guides = listOf(-60.0, -70.0, -80.0),
                modifier = Modifier.padding(16.dp),
            )
        }
        SectionCard {
            ValueRow(stringResource(R.string.signal_latest), describe(known.last(), dbm))
            ValueRow(stringResource(R.string.signal_average), describe(known.average(), dbm))
            ValueRow(stringResource(R.string.signal_weakest), describe(known.min(), dbm))
        }
        Text(stringResource(R.string.signal_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
private fun describe(dbm: Double, unit: String) = "${stringResource(signalQuality(dbm))} · ${formatNumber(dbm, 0)} $unit"

@Composable
internal fun Empty() {
    Text(stringResource(R.string.history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
}
