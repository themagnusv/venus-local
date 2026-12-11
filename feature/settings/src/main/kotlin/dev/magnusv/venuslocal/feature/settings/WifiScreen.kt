package dev.magnusv.venuslocal.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SignalWifi4Bar
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.Wifi1Bar
import androidx.compose.material.icons.rounded.Wifi2Bar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.component.ValueRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.DetailKey
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.device.capability.WifiSetup
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.WithDevice

/** Battery Wi-Fi: current connection, and (on demand) picking a network to move it to. */
@Composable
internal fun WifiScreen(directory: DeviceDirectory, deviceId: String, onBack: () -> Unit) = WithDevice(directory, deviceId) { device, _ ->
    val capabilities by device.capabilities.collectAsStateWithLifecycle()
    val details = capabilities.get<DeviceDetails>()
    val setup = capabilities.get<WifiSetup>()
    val properties = details?.properties?.collectAsStateWithLifecycle()?.value.orEmpty()
    val online by device.online.collectAsStateWithLifecycle()
    LaunchedEffect(details) { details?.reload() }
    var picking by remember { mutableStateOf(false) }
    // One view model for the screen, so the card can show the result after the picker closes.
    val join = setup?.let { s -> viewModel(key = "wifi-join") { WifiJoinViewModel(s) } }
    val joinState = join?.state?.collectAsStateWithLifecycle()?.value
    LaunchedEffect(joinState) {
        if (joinState is WifiJoinViewModel.State.Joined) {
            picking = false
            delay(JOINED_NOTE_MILLIS)
            join.reset()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.setting_wifi), onBack = onBack) { ConnectionIcons(device) } },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ConfigLinkBanner(device, actionableOnly = true)
            ConnectionCard(
                device, properties, online,
                joined = (joinState as? WifiJoinViewModel.State.Joined)?.result?.ssid,
                onChange = { join?.reset(); picking = true }.takeIf { setup != null && !picking },
            )
            // Offer the picker when asked, or straight away when the battery isn't on Wi-Fi.
            if (setup != null && join != null && (picking || !online) && joinState !is WifiJoinViewModel.State.Joined) {
                NetworkPicker(setup, join)
            } else if (setup == null) {
                Text(
                    stringResource(R.string.wifi_help_unsupported),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun ConnectionCard(device: Device, properties: Map<DetailKey, String>, online: Boolean, joined: String?, onChange: (() -> Unit)?) {
    val link by device.configLink.collectAsStateWithLifecycle()
    SectionCard {
        if (joined != null) {
            Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Check, null, tint = EnergyColors.Charging, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.wifi_joined_note, joined), style = MaterialTheme.typography.bodyLarge)
            }
        }
        ValueRow(
            stringResource(R.string.wifi_status),
            stringResource(
                when {
                    online -> R.string.wifi_status_online
                    link == ConfigLinkState.Ready -> R.string.wifi_status_bluetooth
                    else -> R.string.wifi_status_offline
                },
            ),
        )
        properties[DetailKey.WifiNetwork]?.let { ValueRow(stringResource(R.string.details_network), it) }
        properties[DetailKey.WifiSignal]?.let { ValueRow(stringResource(R.string.details_signal), it) }
        (properties[DetailKey.IpAddress] ?: device.identity.addresses.host)?.let { ValueRow(stringResource(R.string.details_ip), it) }
        if (onChange != null) {
            OutlinedButton(onClick = onChange, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("wifi.change")) {
                Text(stringResource(R.string.wifi_change))
            }
        }
    }
}

@Composable
private fun NetworkPicker(setup: WifiSetup, vm: WifiJoinViewModel) {
    val context = LocalContext.current
    val scanner = remember { NearbyNetworks(context) }
    var granted by remember { mutableStateOf(scanner.granted()) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> granted = r.values.all { it } }
    var scanRound by remember { mutableIntStateOf(0) }
    var networks by remember { mutableStateOf<List<NearbyNetwork>?>(null) }
    LaunchedEffect(granted, scanRound) { if (granted) scanner.scan().collect { networks = it } }

    val state by vm.state.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf<NearbyNetwork?>(null) }
    var other by remember { mutableStateOf(false) }

    JoinStatus(state)

    SectionCard(title = stringResource(R.string.wifi_choose)) {
        when {
            !granted -> SettingRow(stringResource(R.string.wifi_scan_permission), icon = Icons.Rounded.Wifi) {
                TextButton({ askPermission.launch(scanner.permissions) }) { Text(stringResource(R.string.link_allow)) }
            }
            networks == null -> SettingRow(stringResource(R.string.wifi_scanning)) { BusyIndicator() }
            else -> {
                networks.orEmpty().forEach { n ->
                    SettingRow(
                        title = n.ssid,
                        icon = signalIcon(n.signal),
                        onClick = { if (n.secured) chosen = n else vm.join(n.ssid, "") },
                        testTag = "wifi.network.${n.ssid}",
                        enabled = state != WifiJoinViewModel.State.Working,
                    ) { if (n.secured) Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                SettingRow(
                    stringResource(R.string.wifi_rescan),
                    icon = Icons.Rounded.Refresh,
                    onClick = { networks = null; scanRound++ },
                )
            }
        }
        SettingRow(stringResource(R.string.wifi_other), icon = Icons.Rounded.Add, onClick = { other = true })
    }
    setup.bandHint?.let {
        Text(
            stringResource(R.string.wifi_join_band, it),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }

    chosen?.let { n -> CredentialsDialog(fixedSsid = n.ssid, onDismiss = { chosen = null }) { ssid, pass -> chosen = null; vm.join(ssid, pass) } }
    if (other) CredentialsDialog(fixedSsid = null, onDismiss = { other = false }) { ssid, pass -> other = false; vm.join(ssid, pass) }
}

@Composable
private fun JoinStatus(state: WifiJoinViewModel.State) {
    val (text, color) = when (state) {
        WifiJoinViewModel.State.Working -> stringResource(R.string.wifi_join_working) to MaterialTheme.colorScheme.onSurface
        is WifiJoinViewModel.State.Joined -> stringResource(R.string.wifi_join_done, state.result.ssid, state.result.ipAddress.orEmpty()) to EnergyColors.Charging
        is WifiJoinViewModel.State.Failed -> stringResource(if (state.noBluetooth) R.string.wifi_join_no_bluetooth else R.string.wifi_join_failed) to MaterialTheme.colorScheme.error
        WifiJoinViewModel.State.Idle -> return
    }
    SectionCard(contentPadding = PaddingValues(16.dp)) {
        if (state == WifiJoinViewModel.State.Working) BusyIndicator()
        Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Password prompt for a listed network, or name + password for "Other network…". */
@Composable
private fun CredentialsDialog(fixedSsid: String?, onDismiss: () -> Unit, onConnect: (String, String) -> Unit) {
    var ssid by remember { mutableStateOf(fixedSsid.orEmpty()) }
    // Kept in plain remember (not saveable) so it never lands in saved instance state.
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(fixedSsid ?: stringResource(R.string.wifi_other)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (fixedSsid == null) {
                    OutlinedTextField(ssid, { ssid = it }, singleLine = true, label = { Text(stringResource(R.string.wifi_join_ssid)) })
                }
                OutlinedTextField(
                    password, { password = it }, singleLine = true,
                    label = { Text(stringResource(R.string.wifi_join_password)) },
                    supportingText = if (fixedSsid == null) ({ Text(stringResource(R.string.wifi_join_password_hint)) }) else null,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    trailingIcon = {
                        IconButton({ show = !show }) {
                            Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, stringResource(R.string.wifi_join_show))
                        }
                    },
                )
            }
        },
        confirmButton = {
            TextButton({ onConnect(ssid.trim(), password) }, enabled = ssid.isNotBlank() && (fixedSsid == null || password.isNotEmpty())) {
                Text(stringResource(R.string.wifi_join_action))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun signalIcon(level: Int) = when {
    level >= -55 -> Icons.Rounded.SignalWifi4Bar
    level >= -70 -> Icons.Rounded.Wifi2Bar
    else -> Icons.Rounded.Wifi1Bar
}

private const val JOINED_NOTE_MILLIS = 6_000L
