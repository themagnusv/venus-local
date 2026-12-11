package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.StatTile
import dev.magnusv.venuslocal.core.designsystem.component.ValueRow
import dev.magnusv.venuslocal.core.designsystem.format.Quantity
import dev.magnusv.venuslocal.core.designsystem.format.Unit as DisplayUnit
import dev.magnusv.venuslocal.core.designsystem.format.text
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.hubapi.BmsDto
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import java.time.Duration
import java.time.Instant

internal data class CellsData(val latest: BmsDto?, val history: List<BmsDto>)

/** The pack as its BMS sees it: every cell's voltage now, and how far apart they drift over time. */
@Composable
internal fun CellsScreen(directory: DeviceDirectory, hub: HubConnection, deviceId: String, onBack: () -> Unit, onOpenHubSetup: () -> Unit) =
    HistoryScreen(
        directory, hub, deviceId, "cells", stringResource(R.string.page_cells), onBack, onOpenHubSetup,
        ranges = listOf(HistoryRange.Day, HistoryRange.Week, HistoryRange.Month),
        fetch = { from, to, points -> CellsData(bmsLatest(deviceId), bms(deviceId, from, to, points)) },
    ) { frame, data ->
        val now = data.latest
        if (now == null || now.cellsMv.isEmpty()) {
            Text(stringResource(R.string.cells_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@HistoryScreen
        }
        val mv = DisplayUnit.MilliVolt.text()
        val volt = DisplayUnit.Volt.text()
        val cells = now.cellsMv
        val spread = cells.max() - cells.min()
        val limits = CellBalance.limits(now.soc, now.currentA)
        val balance = CellBalance.pack(spread, limits)
        BalanceCard(balance, spread, limits)
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatTile(stringResource(R.string.cells_spread), Quantity(spread.toString(), DisplayUnit.MilliVolt), Modifier.weight(1f).fillMaxHeight(), balance.color())
            StatTile(stringResource(R.string.cells_pack), now.voltageV?.let { Quantity(formatNumber(it, 2), DisplayUnit.Volt) }, Modifier.weight(1f).fillMaxHeight(), EnergyColors.Grid)
        }
        SectionCard(title = stringResource(R.string.cells_now, cells.size, age(now.ts))) {
            CellGrid(cells, volt, mv, limits, Modifier.padding(16.dp))
            Text(
                stringResource(R.string.cells_grid_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
        if (data.history.isNotEmpty()) {
            SectionCard(title = stringResource(R.string.cells_range_chart)) {
                LineChart(
                    listOf(
                        Series(stringResource(R.string.cells_highest), EnergyColors.Grid, frame.bmsSlots(data.history) { it.cellsMv.maxOrNull()?.toDouble() }),
                        Series(stringResource(R.string.cells_lowest), EnergyColors.Backup, frame.bmsSlots(data.history) { it.cellsMv.minOrNull()?.toDouble() }),
                    ),
                    unit = mv, ticks = frame.ticks, slotLabel = frame.slotLabel, decimals = 0,
                    modifier = Modifier.padding(16.dp),
                )
            }
            SectionCard(title = stringResource(R.string.cells_spread_chart)) {
                LineChart(
                    listOf(Series(stringResource(R.string.cells_spread), EnergyColors.Backup, frame.bmsSlots(data.history) { b -> b.cellsMv.takeIf { it.isNotEmpty() }?.let { (it.max() - it.min()).toDouble() } }, fill = true)),
                    unit = mv, ticks = frame.ticks, slotLabel = frame.slotLabel, decimals = 0,
                    guides = listOf(CellBalance.MID_WATCH_MV.toDouble()),
                    modifier = Modifier.padding(16.dp),
                )
            }
            SectionCard(title = stringResource(R.string.cells_current_chart)) {
                LineChart(
                    listOf(Series(stringResource(R.string.cells_current), EnergyColors.Grid, frame.bmsSlots(data.history) { it.currentA })),
                    unit = DisplayUnit.Ampere.text(), ticks = frame.ticks, slotLabel = frame.slotLabel,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        SectionCard(title = stringResource(R.string.cells_bms)) {
            now.soc?.let { ValueRow(stringResource(R.string.cells_soc), "$it%") }
            now.currentA?.let { ValueRow(stringResource(R.string.cells_current), "${formatNumber(it, 1)} ${DisplayUnit.Ampere.text()}") }
            now.chargeVoltageV?.let { ValueRow(stringResource(R.string.cells_charge_voltage), "${formatNumber(it, 1)} $volt") }
            now.capacityWh?.let { ValueRow(stringResource(R.string.cells_capacity), "$it ${DisplayUnit.WattHour.text()}") }
            ValueRow(stringResource(R.string.cells_average), "${cells.average().toInt()} $mv")
            now.errorCode?.let { ValueRow(stringResource(R.string.cells_error), it.toString()) }
            now.warningCode?.let { ValueRow(stringResource(R.string.cells_warning), it.toString()) }
        }
        Text(stringResource(R.string.cells_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
private fun CellBalance.State.color(): Color = when (this) {
    CellBalance.State.Good -> EnergyColors.Charging
    CellBalance.State.Watch -> EnergyColors.Warning
    CellBalance.State.Off -> EnergyColors.Danger
}

/** A cell's colour: plain while it's in step with the others, so colour only ever means "look here". */
@Composable
private fun CellBalance.State.cellColor(): Color =
    if (this == CellBalance.State.Good) MaterialTheme.colorScheme.onSurfaceVariant else color()

/** One plain sentence on whether the cells are in step, and what's normal right now. */
@Composable
private fun BalanceCard(state: CellBalance.State, spread: Int, limits: CellBalance.Limits) {
    val headline = stringResource(
        when (state) {
            CellBalance.State.Good -> R.string.cells_balance_good
            CellBalance.State.Watch -> R.string.cells_balance_watch
            CellBalance.State.Off -> R.string.cells_balance_off
        },
    )
    val normal = stringResource(if (limits.atEdge) R.string.cells_limit_edge else R.string.cells_limit_mid, limits.watchMv)
    SectionCard {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val dot = state.color()
            Canvas(Modifier.size(12.dp)) { drawCircle(dot) }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(headline, style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.cells_balance_detail, spread) + " " + normal,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun age(ts: String): String {
    val minutes = runCatching { Duration.between(Instant.parse(ts), Instant.now()).toMinutes() }.getOrDefault(0L)
    return if (minutes < 1) stringResource(R.string.cells_just_now) else stringResource(R.string.cells_minutes_ago, minutes.toInt())
}

private enum class CellView { Voltage, Difference }

/**
 * The pack as BMS apps draw it: a tile per cell with its number, its voltage (or how far it sits
 * from the average) and a gauge placing it between the lowest and highest cell. The lowest and
 * highest are marked; tapping a tile isn't needed to read anything.
 */
@Composable
private fun CellGrid(cells: List<Int>, volt: String, mv: String, limits: CellBalance.Limits, modifier: Modifier = Modifier) {
    var view by rememberSaveable { mutableStateOf(CellView.Voltage) }
    val lowest = cells.min()
    val highest = cells.max()
    val average = cells.average()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            CellView.entries.forEachIndexed { i, v ->
                SegmentedButton(
                    selected = v == view,
                    onClick = { view = v },
                    shape = SegmentedButtonDefaults.itemShape(i, CellView.entries.size),
                    modifier = Modifier.testTag("cells.${v.name.lowercase()}"),
                ) { Text(stringResource(if (v == CellView.Voltage) R.string.cells_view_voltage else R.string.cells_view_difference)) }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            val label = MaterialTheme.colorScheme.onSurfaceVariant
            Extreme(stringResource(R.string.cells_max_short), cells.indexOf(highest) + 1, "${formatNumber(highest / 1000.0, 3)} $volt", label, Modifier.weight(1f))
            Extreme(stringResource(R.string.cells_min_short), cells.indexOf(lowest) + 1, "${formatNumber(lowest / 1000.0, 3)} $volt", label, Modifier.weight(1f))
            Extreme(stringResource(R.string.cells_avg_short), null, "${formatNumber(average / 1000.0, 3)} $volt", label, Modifier.weight(1f))
        }
        cells.withIndex().chunked(COLUMNS).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (i, cell) ->
                    val role = when {
                        highest == lowest -> CellRole.Normal
                        i == cells.indexOf(highest) -> CellRole.Highest
                        i == cells.indexOf(lowest) -> CellRole.Lowest
                        else -> CellRole.Normal
                    }
                    val deviation = cell - average
                    val state = CellBalance.cell(deviation, limits)
                    // How far from the average, on one fixed scale: the end of either side is 50 mV, where a
                    // cell starts to need watching in the middle of the range. The colour follows the limit
                    // that applies right now.
                    val level = (deviation / BAR_FULL_MV).toFloat().coerceIn(-1f, 1f)
                    val value = when (view) {
                        CellView.Voltage -> formatNumber(cell / 1000.0, 3) to volt
                        CellView.Difference -> (cell - average).let { d -> "${if (d >= 0.5) "+" else ""}${formatNumber(d, 0)}" } to mv
                    }
                    val offset = "${if (deviation >= 0.5) "+" else ""}${formatNumber(deviation, 0)} $mv"
                    CellTile(i + 1, value.first, value.second, offset.takeIf { view == CellView.Voltage }, level, role, state, i, Modifier.weight(1f))
                }
                repeat(COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Only marks which cell is highest or lowest; the colour comes from [CellBalance]. */
private enum class CellRole { Normal, Highest, Lowest }

@Composable
private fun Extreme(label: String, cell: Int?, value: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            if (cell != null) "$label · #$cell" else label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun CellTile(
    number: Int, value: String, unit: String, fromAverage: String?, level: Float, role: CellRole, state: CellBalance.State, order: Int, modifier: Modifier,
) {
    val offset by animateFloatAsState(level, tween(700, delayMillis = order * 25), label = "cell")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val tone = state.cellColor()
    // Bars need a colour that shows on the dark card; grey is for text only.
    val bar = if (state == CellBalance.State.Good) EnergyColors.Backup else tone
    val mark = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (state == CellBalance.State.Good) null else BorderStroke(1.dp, tone.copy(alpha = 0.8f)),
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$number", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                fromAverage?.let {
                    Text(" · $it", style = MaterialTheme.typography.labelSmall, color = if (state == CellBalance.State.Good) MaterialTheme.colorScheme.onSurfaceVariant else tone)
                }
                Spacer(Modifier.weight(1f))
                when (role) {
                    CellRole.Highest -> Text("▲", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    CellRole.Lowest -> Text("▼", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    CellRole.Normal -> Unit
                }
            }
            Text(
                buildAnnotatedString {
                    append(value)
                    withStyle(SpanStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(" $unit") }
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (state == CellBalance.State.Good) Color.Unspecified else tone,
                maxLines = 1,
            )
            // Distance from the average: a tick marks the average, the bar grows left (below) or right (above).
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val r = CornerRadius(4.dp.toPx())
                drawRoundRect(track, size = size, cornerRadius = r)
                val mid = size.width / 2
                // At least a sliver, so a cell right on the average still shows which way it leans.
                val length = maxOf(mid * kotlin.math.abs(offset.coerceIn(-1f, 1f)), 3.dp.toPx())
                val start = if (offset >= 0) mid else mid - length
                drawRoundRect(bar, Offset(start, 0f), Size(length, size.height), r)
                drawRect(mark, Offset(mid - 1.dp.toPx(), -2.dp.toPx()), Size(2.dp.toPx(), size.height + 4.dp.toPx()))
            }
        }
    }
}

private const val COLUMNS = 4
private const val BAR_FULL_MV = CellBalance.MID_WATCH_MV / 2.0
