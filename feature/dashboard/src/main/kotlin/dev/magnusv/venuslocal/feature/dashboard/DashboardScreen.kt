package dev.magnusv.venuslocal.feature.dashboard

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ripple
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import dev.magnusv.venuslocal.core.designsystem.component.PRESSED_SCALE
import dev.magnusv.venuslocal.core.designsystem.component.PRESS_MILLIS
import dev.magnusv.venuslocal.core.designsystem.component.QuantityText
import dev.magnusv.venuslocal.core.model.Energy
import dev.magnusv.venuslocal.core.hubapi.EnergyDto
import dev.magnusv.venuslocal.core.hubapi.HubLive
import dev.magnusv.venuslocal.core.hubapi.temperatureC
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.BatteryHero
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.designsystem.component.MessagePanel
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.PowerFlowDiagram
import dev.magnusv.venuslocal.core.designsystem.component.PowerFlowState
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.component.flow
import dev.magnusv.venuslocal.core.designsystem.format.kWhText
import dev.magnusv.venuslocal.core.designsystem.format.quantity
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.change.pendingMode
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.device.status.EnergyRate
import dev.magnusv.venuslocal.core.device.status.TimeLeft
import dev.magnusv.venuslocal.core.model.deliveredPower
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.OfflineBanner
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.core.ui.WithDevice
import dev.magnusv.venuslocal.core.ui.label
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * The BMS reading the hub holds while it's recent (it reads every 5 minutes), else what the battery
 * reported itself; nothing rather than an old value.
 */
private fun temperatureOf(status: BatteryStatus, live: HubLive.Snapshot): Double? {
    val bms = live.bms?.takeIf { b ->
        runCatching { java.time.Duration.between(java.time.Instant.parse(b.ts), java.time.Instant.now()) < BMS_FRESH }.getOrDefault(false)
    }
    return bms?.temperatureC ?: status.temperatureCelsius
}

private val BMS_FRESH = java.time.Duration.ofMinutes(15)

/** Where the dashboard's numbers lead: the statistics menu, energy history, temperature history. */
internal class DashboardStats(val open: () -> Unit, val energy: () -> Unit, val temperature: () -> Unit)

@Composable
internal fun DashboardScreen(
    directory: DeviceDirectory,
    hubLive: HubLive,
    deviceId: String,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMode: () -> Unit,
    stats: DashboardStats,
) = WithDevice(directory, deviceId) { device, changes ->
    HoldConfigLink(device)
    val status by device.status.collectAsStateWithLifecycle()
    val switchingTo = changes.inFlight.collectAsStateWithLifecycle().value.pendingMode()
    val capabilities by device.capabilities.collectAsStateWithLifecycle()
    // The saved list is the source of truth for the name, so a rename shows up immediately.
    val name = directory.saved.collectAsStateWithLifecycle().value.firstOrNull { it.id == deviceId }?.name ?: device.identity.name
    // The hub's numbers, shared with the statistics screens so both always agree.
    val live by hubLive.of(deviceId).collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VenusTopBar(name, onBack = onBack) {
                ConnectionIcons(device)
                IconButton(onOpenSettings, Modifier.testTag("dashboard.settings")) { Icon(Icons.Rounded.Settings, stringResource(R.string.dashboard_settings)) }
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                scope.launch {
                    refreshing = true
                    hubLive.refresh(deviceId)
                    runCatching { device.refresh() }
                    refreshing = false
                }
            },
            modifier = Modifier.padding(padding),
        ) {
            val current = status
            if (current == null) {
                var patient by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { delay(WAITING_HINT_MILLIS); patient = true }
                Column(
                    Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                ) {
                    // One message while waiting; the link banner only when it needs the user (permission, radio off).
                    ConfigLinkBanner(device, actionableOnly = true)
                    if (patient) {
                        MessagePanel(
                            stringResource(R.string.dashboard_waiting_long),
                            stringResource(R.string.dashboard_waiting_long_body),
                            action = { BusyIndicator() },
                        )
                    } else {
                        MessagePanel(stringResource(R.string.dashboard_waiting), action = { BusyIndicator() })
                    }
                }
            } else {
                val dod = (capabilities.setting(SettingId.DepthOfDischarge) as? NumberSetting)?.value?.collectAsStateWithLifecycle()?.value
                DashboardContent(device, current, live, dod, switchingTo, capabilities.get<WorkModeControl>() != null, onOpenMode, stats)
            }
        }
    }
}

@Composable
private fun DashboardContent(
    device: Device,
    status: BatteryStatus,
    live: HubLive.Snapshot,
    depthOfDischarge: Int?,
    switchingTo: WorkMode?,
    hasModes: Boolean,
    onOpenMode: () -> Unit,
    stats: DashboardStats,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        OfflineBanner(device)
        ConfigLinkBanner(device, actionableOnly = true)
        val activity = status.activity.label()
        val flow = status.activity?.flow() ?: 0
        BatteryHero(
            stored = status.storedEnergy,
            stateOfCharge = status.stateOfCharge,
            statusLabel = activity,
            caption = staleCaption(status) ?: status.capacity?.let { stringResource(R.string.dashboard_of_capacity, it.kWhText()) },
            detail = timeLeftText(device.identity.id, status, depthOfDischarge),
            flow = flow,
        )
        PowerFlowDiagram(
            PowerFlowState(
                stateOfCharge = status.stateOfCharge,
                battery = status.deliveredPower(),
                batteryLabel = activity,
                grid = status.gridPower,
                backup = status.backupPower,
                solar = status.solarPower,
                gridLabel = stringResource(R.string.dashboard_grid),
                backupLabel = stringResource(R.string.dashboard_backup),
                solarLabel = stringResource(R.string.dashboard_solar),
                flow = flow,
                reserve = depthOfDischarge?.let { 100 - it },
            ),
        )
        EnergyCard(status, live.today, live.pending, stats.energy)
        SectionCard {
            if (hasModes) {
                NavigationRow(
                    title = stringResource(R.string.dashboard_mode),
                    icon = Icons.Rounded.Tune,
                    // A mode change in flight shows where it's going, marked as not confirmed yet.
                    value = switchingTo?.let { "${it.label()}…" } ?: status.workMode?.label(),
                    onClick = onOpenMode,
                    testTag = "dashboard.mode",
                )
            }
            temperatureOf(status, live)?.let { t ->
                NavigationRow(
                    title = stringResource(R.string.dashboard_temperature),
                    icon = Icons.Rounded.Thermostat,
                    value = String.format(Locale.getDefault(), "%.1f °C", t),
                    onClick = stats.temperature,
                    testTag = "dashboard.temperature",
                )
            }
            NavigationRow(
                title = stringResource(R.string.dashboard_statistics),
                icon = Icons.Rounded.Insights,
                description = stringResource(R.string.dashboard_statistics_desc),
                onClick = stats.open,
                testTag = "dashboard.statistics",
            )
        }
    }
}

/**
 * "≈ 3 h 20 min until empty" (its reserve) while discharging, "≈ 45 min until full" while charging: when
 * the battery stops on its own at its steady rate. Null while idle or when it can't be told.
 */
@Composable
private fun timeLeftText(deviceId: String, status: BatteryStatus, depthOfDischarge: Int?): String? {
    val estimate = remember(deviceId, status.timestamp, depthOfDischarge) { TimeLeft.of(status, depthOfDischarge, EnergyRate.of(deviceId)) }
    return when (estimate) {
        null -> null
        is TimeLeft.AtReserve -> stringResource(R.string.dashboard_time_left_reserve)
        is TimeLeft.UntilReserve -> stringResource(R.string.dashboard_time_until_reserve, durationText(estimate.duration))
        is TimeLeft.UntilFull -> stringResource(R.string.dashboard_time_until_full, durationText(estimate.duration))
    }
}

@Composable
private fun durationText(duration: java.time.Duration): String {
    val shown = TimeLeft.rounded(duration)
    val hours = shown.toHours().toInt()
    val minutes = shown.toMinutesPart()
    return when {
        hours >= 1 && minutes > 0 -> stringResource(R.string.dashboard_hours_minutes, hours, minutes)
        hours >= 1 -> stringResource(R.string.dashboard_hours, hours)
        else -> stringResource(R.string.dashboard_minutes, minutes)
    }
}

/** "Updated 3 min ago" while showing values remembered from an earlier session. */
@Composable
private fun staleCaption(status: BatteryStatus): String? {
    val age = java.time.Duration.between(status.timestamp, java.time.Instant.now())
    if (age.seconds < STALE_AFTER_SECONDS) return null
    val amount = if (age.toHours() >= 1) stringResource(R.string.dashboard_hours, age.toHours().toInt())
    else stringResource(R.string.dashboard_minutes, age.toMinutes().coerceAtLeast(1).toInt())
    return stringResource(R.string.dashboard_updated_ago, amount)
}

/**
 * One card for the day's energy: charged and discharged side by side under a single heading, and a
 * bar splitting the two. Opens the energy history. Falls back to lifetime totals when the device
 * only reports those.
 */
@Composable
private fun EnergyCard(status: BatteryStatus, hubToday: EnergyDto?, hubPending: Boolean, onOpen: () -> Unit) {
    val energy = status.energy
    // The hub's count when there is one: the battery's own day counter leaves out what went through
    // the backup socket, and the statistics pages count it.
    val today = hubPending || hubToday != null || energy?.chargedToday != null || energy?.dischargedToday != null
    // Some firmware reports lifetime totals as a constant 0 over Wi-Fi; that's no information.
    val totalsKnown = (energy?.chargedTotal?.wattHours ?: 0) > 0 || (energy?.dischargedTotal?.wattHours ?: 0) > 0
    if (!today && !totalsKnown) return
    // While the hub's first answer is on its way, show nothing yet rather than the battery's own
    // counters, which count differently and would be replaced a moment later.
    val charged = if (hubPending) null else hubToday?.let { Energy(it.gridInWh) } ?: if (today) energy?.chargedToday else energy?.chargedTotal
    val discharged = if (hubPending) null else hubToday?.let { Energy(it.deliveredWh) } ?: if (today) energy?.dischargedToday else energy?.dischargedTotal
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) PRESSED_SCALE else 1f, tween(PRESS_MILLIS), label = "press")
    val sum = ((charged?.wattHours ?: 0) + (discharged?.wattHours ?: 0)).toFloat()
    val share by animateFloatAsState(if (sum > 0) (charged?.wattHours ?: 0) / sum else 0f, tween(900), label = "share")
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .testTag("dashboard.energy")
            .clickable(interaction, ripple(), onClick = onOpen),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (today) R.string.dashboard_today else R.string.dashboard_total),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                EnergyFigure(stringResource(R.string.dashboard_charged), charged, EnergyColors.Charging, Modifier.weight(1f))
                VerticalDivider(Modifier.fillMaxHeight().padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outline)
                EnergyFigure(stringResource(R.string.dashboard_discharged), discharged, EnergyColors.Discharging, Modifier.weight(1f).padding(start = 20.dp))
            }
            val track = MaterialTheme.colorScheme.surfaceVariant
            Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                val r = CornerRadius(size.height / 2)
                if (sum <= 0f) { drawRoundRect(track, cornerRadius = r); return@Canvas }
                val gap = if (share in 0.001f..0.999f) 4.dp.toPx() else 0f
                val split = (size.width - gap) * share
                if (split > 0f) drawRoundRect(EnergyColors.Charging, size = Size(split, size.height), cornerRadius = r)
                if (size.width - split - gap > 0f) {
                    drawRoundRect(EnergyColors.Discharging, Offset(split + gap, 0f), Size(size.width - split - gap, size.height), r)
                }
            }
        }
    }
}

@Composable
private fun EnergyFigure(label: String, value: Energy?, accent: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(8.dp)) { drawCircle(accent) }
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        AnimatedContent(
            value?.quantity(),
            transitionSpec = { (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut()) },
            label = "energy",
        ) { q ->
            if (q != null) QuantityText(q, MaterialTheme.typography.headlineSmall)
            else Text("—", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val WAITING_HINT_MILLIS = 10_000L
private const val STALE_AFTER_SECONDS = 60L
