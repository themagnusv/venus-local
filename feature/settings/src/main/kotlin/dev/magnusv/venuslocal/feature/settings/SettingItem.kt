package dev.magnusv.venuslocal.feature.settings

import dev.magnusv.venuslocal.core.designsystem.format.text
import dev.magnusv.venuslocal.core.designsystem.format.Unit as DisplayUnit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.ToggleRow
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.Setting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingUnit
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.core.ui.editor.ChoiceSheet
import dev.magnusv.venuslocal.feature.settings.editor.ConfirmDialog
import dev.magnusv.venuslocal.core.ui.editor.NumberSheet

/**
 * One row in the list. Toggles act inline; numbers and choices open an editor. While a change is in
 * flight the row shows its [pending] value and stays locked until the battery confirms or refuses it.
 */
@Composable
internal fun SettingItem(
    setting: Setting<*>,
    presentation: SettingPresentation?,
    pending: Any?,
    onEdit: () -> Unit,
    onApply: (Setting<*>, Any?) -> Unit,
) {
    val busy = pending != null
    val title = settingTitle(setting, presentation)
    val description = listOfNotNull(
        presentation?.description?.let { stringResource(it) },
        stringResource(R.string.not_reported).takeIf { !setting.readable },
    ).joinToString("\n").ifEmpty { null }

    when (setting) {
        is ToggleSetting -> {
            val confirmed by setting.value.collectAsStateWithLifecycle()
            val checked = pending as Boolean? ?: confirmed
            var confirm by remember { mutableStateOf(false) }
            ToggleRow(
                title = title,
                checked = checked,
                icon = presentation?.icon,
                description = description,
                busy = busy,
                testTag = "setting.${setting.id.name}",
                onCheckedChange = { on ->
                    if (!on && presentation?.confirmOff != null) confirm = true else onApply(setting, on)
                },
            )
            if (confirm) {
                val (t, b) = presentation!!.confirmOff!!
                ConfirmDialog(
                    stringResource(t), stringResource(b), stringResource(R.string.confirm_turn_off),
                    onConfirm = { confirm = false; onApply(setting, false) },
                    onDismiss = { confirm = false },
                )
            }
        }
        is NumberSetting, is ChoiceSetting -> {
            val value by setting.value.collectAsStateWithLifecycle()
            NavigationRow(
                title = title,
                icon = presentation?.icon,
                description = description,
                value = formatValue(setting, pending as Int? ?: value),
                onClick = onEdit,
                enabled = !busy,
                testTag = "setting.${setting.id.name}",
            )
        }
    }
}

@Composable
internal fun SettingEditor(setting: Setting<*>, onDismiss: () -> Unit, onApply: (Setting<*>, Any?) -> Unit) {
    val presentation = SettingPresentation.of(setting.id)
    val title = settingTitle(setting, presentation)
    val current = setting.value.collectAsStateWithLifecycle().value as Int?
    val wattWord = DisplayUnit.Watt.text()
    when (setting) {
        is NumberSetting -> when (setting.id) {
            SettingId.LocalApiPort -> PortDialog(title, current ?: 30000, setting.range, onDismiss) { onApply(setting, it) }
            SettingId.DepthOfDischarge -> NumberSheet(
                title, current ?: setting.range.last, setting.range, setting.step, onDismiss, { onApply(setting, it) },
                footnote = stringResource(R.string.dod_range, setting.range.first, setting.range.last),
            ) { DodHeadline(it) }
            else -> NumberSheet(
                title, current ?: setting.range.first, setting.range, setting.step, onDismiss, { onApply(setting, it) },
            ) { Text(unitText(setting.unit, it), style = MaterialTheme.typography.displayMedium) }
        }
        is ChoiceSetting -> ChoiceSheet(
            title = title,
            options = setting.options,
            selected = current,
            label = { setting.label(it) ?: unitText(setting.unit, it, wattWord) },
            onDismiss = onDismiss,
            onSelect = { onApply(setting, it) },
            footnote = presentation?.description?.let { stringResource(it) },
        )
        is ToggleSetting -> Unit
    }
}

/** The app's own title for well-known settings; the driver's name, else the id, for the rest. */
@Composable
private fun settingTitle(setting: Setting<*>, presentation: SettingPresentation?): String =
    presentation?.let { stringResource(it.title) } ?: setting.title ?: setting.id.name

/** "88% usable | 12% reserve", like the battery's own app presents it. */
@Composable
private fun DodHeadline(dod: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$dod%", style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.dod_usable), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${100 - dod}%", style = MaterialTheme.typography.displayMedium, color = EnergyColors.Warning)
            Text(stringResource(R.string.dod_reserve), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PortDialog(title: String, initial: Int, range: IntRange, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by remember { mutableStateOf(initial.toString()) }
    val port = text.toIntOrNull()?.takeIf { it in range }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(5) },
                singleLine = true,
                isError = port == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = { TextButton({ port?.let(onSave) }, enabled = port != null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun formatValue(setting: Setting<*>, value: Int?): String = when {
    // Readable but not loaded yet: show progress, not a misleading "Not set".
    value == null && setting.readable -> "…"
    value == null -> stringResource(R.string.not_set)
    setting is ChoiceSetting -> setting.label(value) ?: unitText(setting.unit, value)
    setting is NumberSetting -> unitText(setting.unit, value)
    else -> value.toString()
}

@Composable
private fun unitText(unit: SettingUnit, value: Int) = unitText(unit, value, DisplayUnit.Watt.text())

private fun unitText(unit: SettingUnit, value: Int, wattWord: String) = when (unit) {
    SettingUnit.Watts -> "$value $wattWord"
    SettingUnit.Percent -> "$value%"
    SettingUnit.None -> value.toString()
}
