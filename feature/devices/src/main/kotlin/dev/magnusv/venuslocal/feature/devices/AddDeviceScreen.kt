package dev.magnusv.venuslocal.feature.devices

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.FOUND_BY_HUB
import dev.magnusv.venuslocal.core.model.PROP_FOUND_BY
import dev.magnusv.venuslocal.transport.ble.BlePermissions
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Finding and adding a battery. With a home server the list comes from it (the battery itself is
 * asked nothing) plus a passive Bluetooth scan; without one, the local network is searched.
 */
@Composable
internal fun AddDeviceScreen(
    directory: DeviceDirectory,
    hasHub: StateFlow<Boolean>,
    onAdded: (String) -> Unit,
    onBack: () -> Unit,
    onOpenHubSetup: () -> Unit,
) {
    val vm = viewModel { AddDeviceViewModel(directory) }
    val state by vm.state.collectAsStateWithLifecycle()
    val hub by hasHub.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var bluetoothGranted by rememberSaveable { mutableStateOf(BlePermissions.granted(context)) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        bluetoothGranted = result.values.all { it }
        if (bluetoothGranted) vm.startSearch()
    }
    val saved by directory.saved.collectAsStateWithLifecycle()
    // A server set up (or forgotten) while this screen is open changes where the search looks.
    LaunchedEffect(hub) { vm.startSearch() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VenusTopBar(stringResource(R.string.add_title), onBack = onBack.takeIf { saved.isNotEmpty() }) {
                AnimatedVisibility(!state.searching, enter = fadeIn(), exit = fadeOut()) {
                    IconButton(vm::startSearch, Modifier.testTag("add.refresh")) { Icon(Icons.Rounded.Refresh, stringResource(R.string.add_search_again)) }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SearchHeader(state.searching, found = state.found.size, hub = hub, bluetooth = bluetoothGranted)

            state.found.forEachIndexed { index, identity ->
                FoundCard(identity, added = saved.any { it.id == identity.id }, order = index, onAdd = { vm.add(identity, onAdded) })
            }

            if (!state.searching && state.found.isEmpty()) {
                Text(
                    stringResource(if (hub) R.string.add_none_body_hub else R.string.add_none_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                )
            }

            if (!bluetoothGranted) {
                SectionCard {
                    SettingRow(stringResource(R.string.add_bluetooth_hint), icon = Icons.Rounded.Bluetooth) {
                        TextButton({ permissions.launch(BlePermissions.required) }) { Text(stringResource(R.string.add_bluetooth_allow)) }
                    }
                }
            }

            if (!hub) {
                SectionCard {
                    SettingRow(
                        stringResource(R.string.add_hub_title),
                        icon = Icons.Rounded.Dns,
                        description = stringResource(R.string.add_hub_body),
                        onClick = onOpenHubSetup,
                        testTag = "add.hub",
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.rotate(-90f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            ManualEntry(probing = state.probing, failed = state.probeFailed) { host -> vm.probe(host) { vm.add(it, onAdded) } }
        }
    }
}

/** Radar pulses while searching, a calm summary once done. */
@Composable
private fun SearchHeader(searching: Boolean, found: Int, hub: Boolean, bluetooth: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val pulse = rememberInfiniteTransition(label = "radar")
    val phase by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(PULSE_MILLIS, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(132.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val max = size.minDimension / 2
                if (searching) {
                    repeat(RINGS) { k ->
                        val t = (phase + k.toFloat() / RINGS) % 1f
                        drawCircle(accent.copy(alpha = (1f - t) * 0.45f), radius = max * (0.35f + 0.65f * t), style = Stroke(2.dp.toPx()))
                    }
                } else {
                    drawCircle(accent.copy(alpha = 0.12f), radius = max * 0.8f)
                }
            }
            Box(Modifier.size(56.dp).background(MaterialTheme.colorScheme.surface, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.BatteryChargingFull, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
            }
        }
        AnimatedContent(searching to found, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "headline") { (busy, count) ->
            Text(
                when {
                    busy -> stringResource(R.string.add_searching_short)
                    count > 0 -> stringResource(R.string.add_found_count, count)
                    else -> stringResource(R.string.add_none_title)
                },
                style = MaterialTheme.typography.titleMedium,
            )
        }
        // Where it looks, so "nothing found" can be understood.
        val sources = buildList {
            if (hub) add(stringResource(R.string.add_source_hub)) else add(stringResource(R.string.add_source_wifi))
            if (bluetooth) add(stringResource(R.string.add_source_bluetooth))
        }.joinToString(" · ")
        Text(sources, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FoundCard(identity: DeviceIdentity, added: Boolean, order: Int, onAdd: () -> Unit) {
    val viaHub = identity.properties[PROP_FOUND_BY] == FOUND_BY_HUB
    val (icon, via) = when {
        viaHub -> Icons.Rounded.Dns to stringResource(R.string.add_via_hub)
        identity.addresses.host != null -> Icons.Rounded.Wifi to stringResource(R.string.add_via_wifi_short)
        else -> Icons.Rounded.Bluetooth to stringResource(R.string.add_via_bluetooth)
    }
    val details = listOfNotNull(
        via,
        identity.addresses.host,
        identity.properties["firmware"]?.let { stringResource(R.string.add_firmware, it) },
    ).joinToString(" · ")
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(order * 60L)
        enter.animateTo(1f, tween(ENTER_MILLIS))
    }
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(confirming) {
        if (confirming) {
            // Let the tick land before the dashboard takes over.
            delay(CONFIRM_MILLIS)
            onAdd()
        }
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = enter.value; translationY = (1f - enter.value) * 8.dp.toPx() }
            .testTag("add.found.${identity.id}"),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(identity.name, style = MaterialTheme.typography.bodyLarge)
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            when {
                added && !confirming -> Text(stringResource(R.string.add_already_added), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                confirming -> AnimatedVisibility(true, enter = scaleIn(tween(TICK_MILLIS), initialScale = 0.8f) + fadeIn(tween(TICK_MILLIS))) {
                    Box(Modifier.size(40.dp).background(EnergyColors.Charging, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Check, stringResource(R.string.add_already_added), tint = MaterialTheme.colorScheme.background)
                    }
                }
                else -> FilledTonalButton({ confirming = true }, Modifier.testTag("add.add.${identity.id}")) { Text(stringResource(R.string.add_action)) }
            }
        }
    }
}

/** For batteries the search can't see; this asks the battery's local API directly, once. */
@Composable
private fun ManualEntry(probing: Boolean, failed: Boolean, onSubmit: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var host by rememberSaveable { mutableStateOf("") }
    val turn by animateFloatAsState(if (open) 180f else 0f, tween(250), label = "turn")
    SectionCard {
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 20.dp, vertical = 16.dp).testTag("add.manual"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.add_manual_title), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.add_manual_desc), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.rotate(turn), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    placeholder = { Text(stringResource(R.string.add_manual_hint)) },
                    singleLine = true,
                    isError = failed,
                    supportingText = if (failed) ({ Text(stringResource(R.string.add_manual_failed)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onSubmit(host) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                PrimaryButton(stringResource(R.string.add_manual_action), { onSubmit(host) }, enabled = host.isNotBlank(), busy = probing)
            }
        }
    }
}

private const val PULSE_MILLIS = 2_400
private const val RINGS = 3
private const val CONFIRM_MILLIS = 550L

private const val ENTER_MILLIS = 240
private const val TICK_MILLIS = 160
