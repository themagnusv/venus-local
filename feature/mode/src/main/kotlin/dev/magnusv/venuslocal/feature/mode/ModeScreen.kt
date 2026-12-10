package dev.magnusv.venuslocal.feature.mode

import dev.magnusv.venuslocal.core.designsystem.format.wattsLabel
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.change.ChangeSubject
import dev.magnusv.venuslocal.core.device.change.isBusy
import dev.magnusv.venuslocal.core.device.change.pendingMode
import dev.magnusv.venuslocal.core.device.change.pendingValue
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.ui.editor.NumberSheet
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import dev.magnusv.venuslocal.core.ui.label

@Composable
internal fun ModeScreen(
    directory: DeviceDirectory,
    deviceId: String,
    onBack: () -> Unit,
    onEditRule: (slot: Int, isNew: Boolean) -> Unit,
) = WithDevice(directory, deviceId) { device, changes ->
    HoldConfigLink(device)
    val vm = viewModel(key = deviceId) { ModeViewModel(device, changes) }
    val capabilities by device.capabilities.collectAsStateWithLifecycle()
    val control = vm.modes ?: return@WithDevice
    val current by control.current.collectAsStateWithLifecycle()
    val picked by vm.picked.collectAsStateWithLifecycle()
    val inFlight by changes.inFlight.collectAsStateWithLifecycle()
    val switchingTo = inFlight.pendingMode()
    val shown = picked ?: switchingTo ?: current
    var quick by remember { mutableStateOf<QuickAction?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.mode_title), onBack = onBack) { ConnectionIcons(device) } },
        bottomBar = {
            AnimatedVisibility(picked != null) {
                PrimaryButton(
                    stringResource(R.string.mode_apply), vm::apply, testTag = "mode.apply",
                    modifier = Modifier.padding(16.dp).navigationBarsPadding(),
                )
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ConfigLinkBanner(device, actionableOnly = true)
            control.supported.forEach { mode ->
                val refresh: (() -> Unit)? = if (mode == WorkMode.Manual && mode == shown && vm.schedule != null) vm::reloadSchedule else null
                ModeCard(
                    mode,
                    selected = mode == shown,
                    switching = mode == switchingTo,
                    // One mode change at a time: picking again waits until the battery confirms this one.
                    enabled = switchingTo == null,
                    onClick = { vm.pick(mode) },
                    onRefresh = refresh,
                ) {
                    if (mode == WorkMode.Manual && mode == shown) {
                        capabilities.get<ScheduleControl>()?.let { RuleList(it, onEditRule) }
                    }
                    if (mode == WorkMode.Ups && mode == shown) {
                        capabilities.settingOf<NumberSetting>(SettingId.UpsChargePower)?.let {
                            UpsPowerRow(it, pending = inFlight.pendingValue(SettingId.UpsChargePower) as Int?, onSave = vm::setUpsPower)
                        }
                    }
                }
            }
            vm.passive?.let { passive ->
                // Timed control is a Wi-Fi command; the card says so instead of failing when Wi-Fi is down.
                val wifiUp by device.online.collectAsStateWithLifecycle()
                QuickControlCard(passive, wifiUp, busy = inFlight.isBusy(ChangeSubject.TimedRun), onOpen = { quick = it }, onStop = vm::stopTimedRun)
                quick?.let { action ->
                    val limit by (if (action == QuickAction.Charge) passive.maxCharge else passive.maxDischarge).collectAsStateWithLifecycle()
                    QuickControlSheet(action, limit, onDismiss = { quick = null }) { power, duration ->
                        quick = null
                        vm.startTimedRun(power, duration)
                    }
                }
            }
            Spacer(Modifier.padding(bottom = 72.dp))
        }
    }
}

@Composable
private fun ModeCard(
    mode: WorkMode,
    selected: Boolean,
    switching: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    extra: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        // The chosen mode sits one surface step up with a faint accent hairline; the radio says the rest.
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)) else null,
        modifier = Modifier.fillMaxWidth().testTag("mode.${mode.name}"),
    ) {
        Column {
            Row(Modifier.padding(start = 8.dp, end = 20.dp, top = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.Top) {
                RadioButton(selected = selected, onClick = onClick, enabled = enabled)
                Column(Modifier.padding(top = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(mode.label(), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(if (switching) R.string.mode_switching else mode.description()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (switching) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (switching) {
                    Box(Modifier.padding(top = 12.dp)) { BusyIndicator() }
                } else if (onRefresh != null) {
                    IconButton(onRefresh) { Icon(Icons.Rounded.Refresh, stringResource(R.string.rules_refresh)) }
                }
            }
            extra()
        }
    }
}

@Composable
private fun RuleList(schedule: ScheduleControl, onEditRule: (Int, Boolean) -> Unit) {
    val rules by schedule.rules.collectAsStateWithLifecycle()
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outline)
    val list = rules
    when {
        list == null -> Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            BusyIndicator()
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.rules_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        list.isEmpty() -> Text(
            stringResource(R.string.rules_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(20.dp),
        )
        else -> list.sortedBy { it.start }.forEach { rule ->
            SettingRow(
                title = rule.timeText(),
                description = rule.summary(),
                onClick = { onEditRule(rule.slot, false) },
                enabled = true,
                testTag = "rule.${rule.slot}",
            ) {
                if (!rule.enabled) Text(stringResource(R.string.rules_off), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (list != null) {
        val free = schedule.freeSlot()
        TextButton(
            onClick = { free?.let { onEditRule(it, true) } },
            enabled = free != null,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("mode.addRule"),
        ) {
            Icon(Icons.Rounded.Add, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if (free != null) R.string.rules_add else R.string.rules_full))
        }
    }
}

@Composable
private fun UpsPowerRow(setting: NumberSetting, pending: Int?, onSave: (Int) -> Unit) {
    val value by setting.value.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf(false) }
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outline)
    NavigationRow(
        title = stringResource(R.string.ups_power),
        value = (pending ?: value)?.let { wattsLabel(it) } ?: "…",
        onClick = { editing = true },
        enabled = pending == null,
    )
    if (editing) {
        NumberSheet(
            title = stringResource(R.string.ups_power),
            initial = value ?: setting.range.last,
            range = setting.range,
            step = setting.step,
            onDismiss = { editing = false },
            onSave = { editing = false; onSave(it) },
        ) { Text(wattsLabel(it), style = MaterialTheme.typography.displayMedium) }
    }
}

private fun WorkMode.description() = when (this) {
    WorkMode.SelfConsumption -> R.string.mode_self_consumption_desc
    WorkMode.AiOptimization -> R.string.mode_ai_desc
    WorkMode.Manual -> R.string.mode_manual_desc
    WorkMode.Ups -> R.string.mode_ups_desc
    WorkMode.Passive -> R.string.quick_discharge_desc
}
