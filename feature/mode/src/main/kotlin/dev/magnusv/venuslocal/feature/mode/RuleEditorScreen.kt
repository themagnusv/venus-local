package dev.magnusv.venuslocal.feature.mode

import dev.magnusv.venuslocal.core.designsystem.format.wattsLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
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
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.WheelPicker
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.ToggleRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.change.ChangeSubject
import dev.magnusv.venuslocal.core.device.change.isBusy
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.core.ui.ConfigLinkBanner
import dev.magnusv.venuslocal.core.ui.ConnectionIcons
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import java.time.DayOfWeek
import java.time.LocalTime
import kotlin.math.roundToInt

@Composable
internal fun RuleEditorScreen(
    directory: DeviceDirectory,
    deviceId: String,
    slot: Int,
    isNew: Boolean,
    onDone: () -> Unit,
) = WithDevice(directory, deviceId) { device, changes ->
    HoldConfigLink(device)
    val vm = viewModel(key = deviceId) { ModeViewModel(device, changes) }
    val schedule = device.capabilities.collectAsStateWithLifecycle().value.get<ScheduleControl>() ?: return@WithDevice
    val existing = schedule.rules.collectAsStateWithLifecycle().value?.firstOrNull { it.slot == slot }
    val limits by schedule.limits.collectAsStateWithLifecycle()
    var rule by remember(existing) {
        mutableStateOf(
            existing ?: ScheduleRule(
                slot = slot,
                start = LocalTime.of(0, 0),
                end = LocalTime.of(6, 0),
                days = DayOfWeek.entries.toSet(),
                action = ScheduleAction.Charge,
                power = Power(800.coerceIn(limits.chargePower)),
                enabled = true,
            ),
        )
    }
    // Saving or deleting this slot, from here or from an earlier visit to this editor.
    val working = changes.inFlight.collectAsStateWithLifecycle().value.isBusy(ChangeSubject.Rule(slot))

    val error = when {
        rule.end <= rule.start -> R.string.rule_error_time
        rule.days.isEmpty() -> R.string.rule_error_days
        else -> null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(if (isNew) R.string.rule_new else R.string.rule_edit), onBack = onDone) { ConnectionIcons(device) } },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            ConfigLinkBanner(device, actionableOnly = true)

            SectionCard(title = stringResource(R.string.rule_time), contentPadding = PaddingValues(16.dp)) {
                TimeRangeWheels(
                    start = rule.start,
                    end = rule.end,
                    onStart = { rule = rule.copy(start = it) },
                    onEnd = { rule = rule.copy(end = it) },
                )
            }

            SectionCard(title = stringResource(R.string.rule_action), contentPadding = PaddingValues(16.dp)) {
                val actions = ScheduleAction.entries.filter { it in limits.actions }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    actions.forEachIndexed { i, action ->
                        SegmentedButton(
                            selected = rule.action == action,
                            onClick = {
                                // Keep the power valid for the newly chosen direction (e.g. 2500 W charge → 800 W discharge).
                                val range = limits.powerRange(action)
                                rule = rule.copy(action = action, power = if (range.isEmpty()) rule.power else Power(rule.power.watts.coerceIn(range)))
                            },
                            shape = SegmentedButtonDefaults.itemShape(i, actions.size),
                        ) { Text(action.label(), maxLines = 1) }
                    }
                }
                val range = limits.powerRange(rule.action)
                if (!range.isEmpty()) {
                    Text(
                        wattsLabel(rule.power.watts),
                        style = MaterialTheme.typography.displayMedium,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 16.dp),
                    )
                    Slider(
                        value = rule.power.watts.toFloat(),
                        onValueChange = { v ->
                            val stepped = (v / limits.powerStep).roundToInt() * limits.powerStep
                            rule = rule.copy(power = Power(stepped.coerceIn(range)))
                        },
                        valueRange = range.first.toFloat()..range.last.toFloat(),
                    )
                    Text(
                        stringResource(R.string.rule_power_range, range.first, range.last),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    )
                }
            }

            SectionCard(title = stringResource(R.string.rule_days), contentPadding = PaddingValues(16.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    localeWeek().forEach { day ->
                        FilterChip(
                            selected = day in rule.days,
                            onClick = { rule = rule.copy(days = if (day in rule.days) rule.days - day else rule.days + day) },
                            label = { Text(day.short()) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                        )
                    }
                }
            }

            SectionCard {
                ToggleRow(stringResource(R.string.rule_enabled), checked = rule.enabled, onCheckedChange = { rule = rule.copy(enabled = it) })
            }

            if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            PrimaryButton(stringResource(R.string.rule_save), { vm.save(rule, onDone) }, enabled = error == null, busy = working, testTag = "rule.save")
            if (!isNew) {
                TextButton({ vm.delete(slot, onDone) }, modifier = Modifier.fillMaxWidth().testTag("rule.delete"), enabled = !working) {
                    Text(stringResource(R.string.rule_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

}

/** Start and end as "HH : MM — HH : MM" wheels with a highlighted selection band, as in the vendor app. */
@Composable
private fun TimeRangeWheels(start: LocalTime, end: LocalTime, onStart: (LocalTime) -> Unit, onEnd: (LocalTime) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TimeLabel(stringResource(R.string.rule_start), start)
            TimeLabel(stringResource(R.string.rule_end), end)
        }
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(top = 12.dp)) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {}
            Row(verticalAlignment = Alignment.CenterVertically) {
                WheelPicker(24, start.hour, { onStart(start.withHour(it)) })
                Text(":", style = MaterialTheme.typography.headlineSmall)
                WheelPicker(60, start.minute, { onStart(start.withMinute(it)) })
                Text("  —  ", style = MaterialTheme.typography.headlineSmall)
                WheelPicker(24, end.hour, { onEnd(end.withHour(it)) })
                Text(":", style = MaterialTheme.typography.headlineSmall)
                WheelPicker(60, end.minute, { onEnd(end.withMinute(it)) })
            }
        }
    }
}

@Composable
private fun TimeLabel(label: String, time: LocalTime) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("%02d:%02d".format(time.hour, time.minute), style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
    }
}
