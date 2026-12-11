package dev.magnusv.venuslocal.feature.settings

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ElectricalServices
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.DetailKey
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.device.capability.FirmwareUpdate
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.change.ChangeSubject
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.device.change.isBusy
import dev.magnusv.venuslocal.core.device.change.pendingMode
import dev.magnusv.venuslocal.core.device.change.pendingValue
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import dev.magnusv.venuslocal.core.ui.label

internal class SettingsNavigation(
    val onOpenMode: () -> Unit,
    val onOpenDetails: () -> Unit,
    val onOpenFirmware: () -> Unit,
    val onOpenWifi: () -> Unit,
    val onOpenGridLimit: () -> Unit,
    val onOpenAbout: () -> Unit,
    val onOpenStatistics: () -> Unit,
    val onOpenLiveLog: () -> Unit,
    val onOpenHomeServer: () -> Unit,
)

@Composable
internal fun SettingsScreen(
    directory: DeviceDirectory,
    hub: HubConnection,
    deviceId: String,
    onBack: () -> Unit,
    navigation: SettingsNavigation,
) = WithDevice(directory, deviceId) { device, changes ->
    HoldConfigLink(device)
    val capabilities by device.capabilities.collectAsStateWithLifecycle()
    val inFlight by changes.inFlight.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<SettingId?>(null) }
    val peakOn = capabilities.setting(SettingId.PeakShaving)?.value?.collectAsStateWithLifecycle()?.value == true
    val hubAddress = hub.settings.collectAsStateWithLifecycle().value?.address

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.settings_title), onBack = onBack) { ConnectionIcons(device) } },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 0.dp),
        ) {
            // The gaps go with the items, so a hidden banner leaves no extra space above the first card.
            item { ConfigLinkBanner(device, Modifier.padding(bottom = 20.dp), actionableOnly = true) }
            SETTINGS_LAYOUT.forEachIndexed { index, section ->
                val entries = section.entries.filter { it.isAvailable(capabilities, peakOn) }
                if (entries.isEmpty()) return@forEachIndexed
                item(key = "section-$index") {
                    SectionCard(Modifier.padding(bottom = 20.dp), title = section.title?.let { stringResource(it) }) {
                        entries.forEach { entry ->
                            Entry(entry, device, changes, capabilities, inFlight, navigation, hubAddress, onEdit = { editing = it })
                        }
                    }
                }
            }
            // Settings this app doesn't know yet (a newer firmware or another driver), shown plainly.
            val others = capabilities.settings.filter { it.id !in PLACED_SETTINGS }
            if (others.isNotEmpty()) item(key = "section-other") {
                SectionCard(Modifier.padding(bottom = 20.dp), title = stringResource(R.string.group_other)) {
                    others.forEach { setting ->
                        SettingItem(setting, null, inFlight.pendingValue(setting.id), onEdit = { editing = setting.id }, onApply = changes::set)
                    }
                }
            }
        }
    }

    editing?.let { id ->
        capabilities.setting(id)?.let { setting ->
            SettingEditor(setting, onDismiss = { editing = null }, onApply = { s, v -> changes.set(s, v); editing = null })
        }
    }
}

private fun SettingsEntry.isAvailable(capabilities: Capabilities, peakOn: Boolean): Boolean = when (this) {
    is SettingsEntry.Value -> capabilities.setting(id) != null && (id != SettingId.PeakShavingLimit || peakOn)
    SettingsEntry.Wifi, SettingsEntry.Details -> capabilities.has<DeviceDetails>()
    SettingsEntry.Mode -> capabilities.has<WorkModeControl>()
    SettingsEntry.Firmware -> capabilities.has<FirmwareUpdate>()
    SettingsEntry.Time -> capabilities.has<ClockControl>()
    SettingsEntry.GridLimit -> GRID_LIMIT_SETTINGS.any { capabilities.setting(it) != null }
    SettingsEntry.About, SettingsEntry.Statistics, SettingsEntry.LiveLog, SettingsEntry.HomeServer -> true
}

@Composable
private fun Entry(
    entry: SettingsEntry,
    device: Device,
    changes: DeviceChanges,
    capabilities: Capabilities,
    inFlight: List<DeviceChanges.InFlight>,
    navigation: SettingsNavigation,
    hubAddress: String?,
    onEdit: (SettingId) -> Unit,
) {
    when (entry) {
        is SettingsEntry.Value -> {
            val setting = capabilities.setting(entry.id) ?: return
            SettingItem(setting, SettingPresentation.of(entry.id), inFlight.pendingValue(setting.id), onEdit = { onEdit(setting.id) }, onApply = changes::set)
        }
        SettingsEntry.Wifi -> {
            val ip = capabilities.get<DeviceDetails>()?.properties?.collectAsStateWithLifecycle()?.value?.get(DetailKey.IpAddress)
                ?: device.identity.addresses.host
            NavigationRow(
                title = stringResource(R.string.setting_wifi),
                icon = Icons.Rounded.Wifi,
                description = ip?.let { stringResource(R.string.setting_wifi_ip, it) },
                onClick = navigation.onOpenWifi,
                testTag = "settings.wifi",
            )
        }
        SettingsEntry.Mode -> {
            // While a mode change is in flight, show where it's going rather than where it was.
            val mode = inFlight.pendingMode() ?: device.status.collectAsStateWithLifecycle().value?.workMode
            NavigationRow(stringResource(R.string.setting_mode), navigation.onOpenMode, icon = Icons.Rounded.Tune, value = mode?.label(), testTag = "settings.mode")
        }
        SettingsEntry.Time -> NavigationRow(
            title = stringResource(R.string.setting_time),
            icon = Icons.Rounded.Schedule,
            description = stringResource(R.string.details_clock_desc),
            value = stringResource(R.string.setting_time_sync),
            onClick = changes::syncClock,
            enabled = !inFlight.isBusy(ChangeSubject.Clock),
            testTag = "settings.time",
        )
        SettingsEntry.GridLimit -> NavigationRow(
            title = stringResource(R.string.setting_grid_limit),
            icon = Icons.Rounded.ElectricalServices,
            description = stringResource(R.string.setting_grid_limit_desc),
            onClick = navigation.onOpenGridLimit,
            testTag = "settings.gridLimit",
        )
        SettingsEntry.Details -> NavigationRow(
            title = stringResource(R.string.setting_details),
            description = stringResource(R.string.setting_details_desc),
            icon = Icons.Rounded.Info,
            onClick = navigation.onOpenDetails,
            testTag = "settings.details",
        )
        SettingsEntry.Firmware -> NavigationRow(
            title = stringResource(R.string.setting_firmware),
            icon = Icons.Rounded.SystemUpdate,
            value = capabilities.get<FirmwareUpdate>()?.installed?.collectAsStateWithLifecycle()?.value?.toString(),
            onClick = navigation.onOpenFirmware,
            testTag = "settings.firmware",
        )
        SettingsEntry.Statistics -> NavigationRow(
            title = stringResource(R.string.setting_statistics),
            description = stringResource(R.string.setting_statistics_desc),
            icon = Icons.Rounded.BarChart,
            onClick = navigation.onOpenStatistics,
            testTag = "settings.statistics",
        )
        SettingsEntry.LiveLog -> NavigationRow(
            title = stringResource(R.string.setting_live_log),
            description = stringResource(R.string.setting_live_log_desc),
            icon = Icons.Rounded.Terminal,
            onClick = navigation.onOpenLiveLog,
            testTag = "settings.liveLog",
        )
        SettingsEntry.HomeServer -> NavigationRow(
            title = stringResource(R.string.setting_home_server),
            icon = Icons.Rounded.Dns,
            description = hubAddress ?: stringResource(R.string.setting_home_server_none),
            onClick = navigation.onOpenHomeServer,
            testTag = "settings.homeServer",
        )
        SettingsEntry.About -> NavigationRow(
            title = stringResource(R.string.about_title),
            description = stringResource(R.string.about_row_desc),
            icon = Icons.Rounded.Info,
            onClick = navigation.onOpenAbout,
            testTag = "settings.about",
        )
    }
}
