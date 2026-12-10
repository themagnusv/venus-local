package dev.magnusv.venuslocal.feature.mode

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.NavigationRow
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.format.wattsLabel
import dev.magnusv.venuslocal.core.device.capability.PassiveControl
import dev.magnusv.venuslocal.core.device.capability.PassiveRun
import kotlinx.coroutines.delay

/** "Right now": start a timed charge or discharge, or follow and stop the one that's running. */
@Composable
internal fun QuickControlCard(passive: PassiveControl, wifiUp: Boolean, busy: Boolean, onOpen: (QuickAction) -> Unit, onStop: () -> Unit) {
    val run by passive.active.collectAsStateWithLifecycle()
    val needsWifi = stringResource(R.string.quick_needs_wifi).takeUnless { wifiUp }
    SectionCard(title = stringResource(R.string.quick_title)) {
        QuickAction.entries.forEach { action ->
            val title = stringResource(if (action == QuickAction.Charge) R.string.quick_charge else R.string.quick_discharge)
            val icon = if (action == QuickAction.Charge) Icons.Rounded.BatteryChargingFull else Icons.Rounded.Bolt
            val current = run?.takeIf { it.action == action }
            if (current != null) {
                RunningRow(title, icon, current, stopEnabled = wifiUp && !busy, onStop = onStop, tag = "mode.${action.tag}")
            } else {
                NavigationRow(
                    title, onClick = { onOpen(action) }, testTag = "mode.${action.tag}",
                    icon = icon, enabled = wifiUp && !busy,
                    description = needsWifi ?: stringResource(if (action == QuickAction.Charge) R.string.quick_charge_desc else R.string.quick_discharge_desc),
                )
            }
        }
    }
}

@Composable
private fun RunningRow(title: String, icon: ImageVector, run: PassiveRun, stopEnabled: Boolean, onStop: () -> Unit, tag: String) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(run) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val left = ((run.endsAt - now).coerceAtLeast(0) + 59_999) / 60_000
    Column {
        SettingRow(
            title = title,
            icon = icon,
            description = stringResource(R.string.quick_running, wattsLabel(run.power.abs.watts), left.toInt()),
            testTag = tag,
        ) {
            TextButton(onStop, enabled = stopEnabled, modifier = Modifier.testTag("quick.stop")) {
                Text(stringResource(R.string.quick_stop), color = MaterialTheme.colorScheme.error)
            }
        }
        // Moving bar: the run is live even when the power hardly changes.
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp))
    }
}

private val PassiveRun.action get() = if (power.watts < 0) QuickAction.Charge else QuickAction.Discharge
private val QuickAction.tag get() = if (this == QuickAction.Charge) "chargeNow" else "dischargeNow"
