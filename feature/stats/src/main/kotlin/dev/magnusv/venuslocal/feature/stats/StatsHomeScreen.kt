package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.format.Unit as DisplayUnit
import dev.magnusv.venuslocal.core.designsystem.format.quantity
import dev.magnusv.venuslocal.core.designsystem.format.text
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.hubapi.EnergyDto
import dev.magnusv.venuslocal.core.hubapi.EventDto
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubLive
import dev.magnusv.venuslocal.core.hubapi.temperatureC
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.deliveredPower
import dev.magnusv.venuslocal.core.ui.label
import dev.magnusv.venuslocal.core.hubapi.SampleDto
import dev.magnusv.venuslocal.core.hubapi.StatsPeriod
import dev.magnusv.venuslocal.core.hubapi.client
import dev.magnusv.venuslocal.core.model.Energy
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** What the menu tiles preview; each part is null when the hub couldn't provide it. */
internal data class StatsOverview(
    val latest: SampleDto?,
    val events: List<EventDto>,
)

internal class StatsHomeViewModel(private val hub: HubConnection, private val deviceId: String) : ViewModel() {
    private val _state = MutableStateFlow<HubState<StatsOverview>>(HubState.Loading)
    val state: StateFlow<HubState<StatsOverview>> = _state.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    init {
        viewModelScope.launch { hub.settings.collect { load() } }
    }

    fun refresh() = viewModelScope.launch {
        _refreshing.value = true
        load().join()
        _refreshing.value = false
    }

    fun load() = viewModelScope.launch {
        val client = hub.client() ?: run { _state.value = HubState.NotConfigured; return@launch }
        _state.value = runCatching {
            coroutineScope {
                // One failing part (an older hub without BMS data, say) mustn't blank the whole menu.
                val devices = async { client.devices() }
                val events = async { runCatching { client.events(deviceId, limit = 50) }.getOrDefault(emptyList()) }
                StatsOverview(devices.await().firstOrNull { it.id == deviceId }?.latest, events.await())
            }
        }.fold({ HubState.Ready(it) }, { HubState.Failed(it.message) })
    }
}

/** Opens each kind of history; the tiles show where things stand right now. */
@Composable
internal fun StatsHomeScreen(
    directory: DeviceDirectory,
    hub: HubConnection,
    hubLive: HubLive,
    deviceId: String,
    onBack: () -> Unit,
    onOpenHubSetup: () -> Unit,
    open: (StatsPage) -> Unit,
) = WithDevice(directory, deviceId) { device, _ ->
    HoldConfigLink(device)
    val vm = viewModel(key = "stats-home-$deviceId") { StatsHomeViewModel(hub, deviceId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    // Live values come from the same places as the dashboard's, so the two never disagree.
    val status by device.status.collectAsStateWithLifecycle()
    val live by hubLive.of(deviceId).collectAsStateWithLifecycle()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.stats_title), onBack = onBack) },
    ) { padding ->
        PullToRefreshBox(refreshing, onRefresh = { hubLive.refresh(deviceId); vm.refresh() }, modifier = Modifier.padding(padding)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HubContent(state, onSetup = onOpenHubSetup, onRetry = { vm.load() }) { o -> Tiles(o, status, live, open) }
                SectionCard {
                    NavigationRow(
                        title = stringResource(R.string.log_title),
                        description = stringResource(R.string.log_row_desc),
                        icon = Icons.Rounded.Terminal,
                        onClick = { open(StatsPage.Log) },
                        testTag = "stats.log",
                    )
                }
            }
        }
    }
}

@Composable
private fun Tiles(o: StatsOverview, status: BatteryStatus?, live: HubLive.Snapshot, open: (StatsPage) -> Unit) {
    val celsius = DisplayUnit.Celsius.text()
    val mv = DisplayUnit.MilliVolt.text()
    val volt = DisplayUnit.Volt.text()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Today's energy leads: the one tile with a chart, across the full width.
        val charged = live.today?.let { Energy(it.gridInWh).quantity() }
        val delivered = live.today?.let { Energy(it.deliveredWh).quantity() }
        PreviewTile(
            title = stringResource(R.string.page_energy),
            value = charged?.value,
            unit = charged?.unit?.text(),
            detail = delivered?.let { stringResource(R.string.page_energy_detail, "${it.value} ${it.unit.text()}") },
            onClick = { open(StatsPage.Energy) },
            modifier = Modifier.fillMaxWidth(),
            testTag = "stats.energy",
            order = 0,
        ) { live.today?.let { EnergyDayChart(it) } }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val soc = status?.stateOfCharge ?: o.latest?.soc
            val power = status?.deliveredPower()?.watts?.let { kotlin.math.abs(it) }
            PreviewTile(
                title = stringResource(R.string.page_power),
                value = soc?.toString(),
                unit = "%",
                detail = listOfNotNull(status?.activity?.label(), power?.let { "$it ${DisplayUnit.Watt.text()}" }).joinToString(" · ").ifEmpty { null },
                onClick = { open(StatsPage.Power) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                testTag = "stats.power",
                order = 1,
            )
            val temp = live.bms?.temperatureC ?: o.latest?.temperatureC
            PreviewTile(
                title = stringResource(R.string.page_temperature),
                value = temp?.let { formatNumber(it, 1) },
                unit = celsius,
                detail = live.bms?.mosfetTempC?.let { stringResource(R.string.page_temperature_detail, "${formatNumber(it, 1)} $celsius") },
                onClick = { open(StatsPage.Temperature) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                testTag = "stats.temperature",
                order = 2,
            )
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val cells = live.bms?.cellsMv.orEmpty()
            PreviewTile(
                title = stringResource(R.string.page_cells),
                value = cells.takeIf { it.isNotEmpty() }?.let { "Δ ${it.max() - it.min()}" },
                unit = mv,
                detail = live.bms?.voltageV?.let { v -> stringResource(R.string.page_cells_detail, cells.size, "${formatNumber(v, 2)} $volt") },
                onClick = { open(StatsPage.Cells) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                testTag = "stats.cells",
                order = 3,
            )
            val rssi = o.latest?.wifiRssi
            PreviewTile(
                title = stringResource(R.string.page_signal),
                value = rssi?.toString(),
                unit = DisplayUnit.Dbm.text(),
                detail = rssi?.let { stringResource(signalQuality(it.toDouble())) },
                onClick = { open(StatsPage.Signal) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                testTag = "stats.signal",
                order = 4,
            )
        }
        val since = Instant.now().minus(Duration.ofDays(1))
        val recent = o.events.count { runCatching { Instant.parse(it.ts).isAfter(since) }.getOrDefault(false) }
        PreviewTile(
            title = stringResource(R.string.page_events),
            value = recent.toString(),
            unit = stringResource(R.string.page_events_unit),
            detail = o.events.firstOrNull()?.title ?: stringResource(R.string.events_none_short),
            onClick = { open(StatsPage.Events) },
            modifier = Modifier.fillMaxWidth(),
            testTag = "stats.events",
            order = 5,
        )
    }
}

/**
 * Today hour by hour, mirrored: what was charged rises above the line, what was delivered hangs
 * below it. The line sits where the two sides' peaks split the height, so a day of mostly one
 * kind still fills the chart.
 */
@Composable
private fun EnergyDayChart(today: EnergyDto) {
    val slots = energySlots(StatsPeriod.Day, LocalDate.now(), today.buckets, java.time.ZoneId.systemDefault(), java.util.Locale.getDefault())
    val peakUp = slots.maxOfOrNull { it.up } ?: 0.0
    val peakDown = slots.maxOfOrNull { it.down } ?: 0.0
    val axis = MaterialTheme.colorScheme.outline
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width / slots.size
        val share = if (peakUp + peakDown > 0) (peakUp / (peakUp + peakDown)).toFloat().coerceIn(0.15f, 0.85f) else 0.5f
        val gap = 1.dp.toPx()
        val mid = size.height * share
        val bar = (w * 0.6f).coerceAtLeast(2.dp.toPx())
        val r = androidx.compose.ui.geometry.CornerRadius(minOf(bar / 2, 2.dp.toPx()))
        drawLine(axis, androidx.compose.ui.geometry.Offset(0f, mid), androidx.compose.ui.geometry.Offset(size.width, mid), strokeWidth = 1.dp.toPx())
        slots.forEachIndexed { i, s ->
            val up = if (peakUp > 0) (s.up / peakUp * (mid - gap)).toFloat() else 0f
            val down = if (peakDown > 0) (s.down / peakDown * (size.height - mid - gap)).toFloat() else 0f
            val x = i * w + (w - bar) / 2
            if (up > 0.5f) drawRoundRect(EnergyColors.Charging, androidx.compose.ui.geometry.Offset(x, mid - gap - up), androidx.compose.ui.geometry.Size(bar, up), r)
            if (down > 0.5f) drawRoundRect(EnergyColors.Discharging, androidx.compose.ui.geometry.Offset(x, mid + gap), androidx.compose.ui.geometry.Size(bar, down), r)
        }
    }
}

internal fun signalQuality(dbm: Double) = when {
    dbm >= -60 -> R.string.signal_excellent
    dbm >= -70 -> R.string.signal_good
    dbm >= -80 -> R.string.signal_fair
    else -> R.string.signal_poor
}
