package dev.magnusv.venuslocal.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.ValueRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.DetailKey
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.device.capability.FactoryReset
import dev.magnusv.venuslocal.core.device.capability.ResetKind
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.ChangeSubject
import dev.magnusv.venuslocal.core.device.change.isBusy
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import dev.magnusv.venuslocal.core.ui.editor.ChoiceSheet
import dev.magnusv.venuslocal.feature.settings.editor.ConfirmDialog

@Composable
internal fun DeviceDetailsScreen(directory: DeviceDirectory, deviceId: String, onBack: () -> Unit) = WithDevice(directory, deviceId) { device, changes ->
    HoldConfigLink(device)
    val capabilities by device.capabilities.collectAsStateWithLifecycle()
    val inFlight by changes.inFlight.collectAsStateWithLifecycle()
    val details = capabilities.get<DeviceDetails>()
    val context = LocalContext.current
    LaunchedEffect(details) { details?.reload() }

    val properties = details?.properties?.collectAsStateWithLifecycle()?.value.orEmpty()
    val firmware = details?.firmware?.collectAsStateWithLifecycle()?.value
    val link by device.configLink.collectAsStateWithLifecycle()
    LaunchedEffect(link) { details?.reload() } // pick up Bluetooth-only details once connected

    var resetPicker by remember { mutableStateOf(false) }
    var resetKind by remember { mutableStateOf<ResetKind?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.details_title), onBack = onBack) { ConnectionIcons(device) } },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ConfigLinkBanner(device, actionableOnly = true)
            SectionCard {
                DETAIL_LABELS.forEach { (key, label) ->
                    properties[key]?.let { ValueRow(stringResource(label), it) }
                }
            }
            if (firmware != null && firmware.components.isNotEmpty()) {
                SectionCard(title = stringResource(R.string.details_firmware)) {
                    firmware.components.forEach { ValueRow(it.name, it.version) }
                }
            }
            val clock = capabilities.get<ClockControl>()
            val reset = capabilities.get<FactoryReset>()
            if (clock != null || reset != null) {
                SectionCard(title = stringResource(R.string.details_actions)) {
                    if (clock != null) {
                        NavigationRow(
                            stringResource(R.string.details_clock), onClick = changes::syncClock, enabled = !inFlight.isBusy(ChangeSubject.Clock),
                            icon = Icons.Rounded.Schedule, description = stringResource(R.string.details_clock_desc),
                        )
                    }
                    if (reset != null) {
                        NavigationRow(
                            stringResource(R.string.details_reset), onClick = { resetPicker = true }, enabled = !inFlight.isBusy(ChangeSubject.Reset),
                            icon = Icons.Rounded.RestartAlt, description = stringResource(R.string.details_reset_desc),
                        )
                    }
                }
            }
        }
    }

    val reset = capabilities.get<FactoryReset>()
    if (resetPicker && reset != null) {
        val labels = mapOf(ResetKind.SettingsOnly to R.string.details_reset_settings, ResetKind.Everything to R.string.details_reset_all)
        ChoiceSheet(
            title = stringResource(R.string.details_reset),
            options = reset.options.map { it.ordinal },
            selected = null,
            label = { context.getString(labels.getValue(ResetKind.entries[it])) },
            onDismiss = { resetPicker = false },
            onSelect = { resetPicker = false; resetKind = ResetKind.entries[it] },
        )
    }
    resetKind?.let { kind ->
        ConfirmDialog(
            title = stringResource(R.string.details_reset_confirm_title),
            body = stringResource(if (kind == ResetKind.Everything) R.string.details_reset_all_body else R.string.details_reset_confirm_body),
            confirm = stringResource(R.string.details_reset_action),
            onConfirm = { resetKind = null; changes.submit(Change.Reset(kind)) },
            onDismiss = { resetKind = null },
        )
    }
}

private val DETAIL_LABELS = listOf(
    DetailKey.Model to R.string.details_model,
    DetailKey.SerialNumber to R.string.details_serial,
    DetailKey.WifiNetwork to R.string.details_network,
    DetailKey.WifiSignal to R.string.details_signal,
    DetailKey.IpAddress to R.string.details_ip,
    DetailKey.BluetoothAddress to R.string.details_bt,
    DetailKey.WifiMac to R.string.details_wifi_mac,
)
