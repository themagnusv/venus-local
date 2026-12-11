package dev.magnusv.venuslocal.core.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.core.model.WorkMode

@Composable
fun BatteryActivity?.label(): String = stringResource(
    when (this) {
        BatteryActivity.Standby -> R.string.activity_standby
        BatteryActivity.Charging -> R.string.activity_charging
        BatteryActivity.Discharging -> R.string.activity_discharging
        BatteryActivity.Backup -> R.string.activity_backup
        BatteryActivity.Sleeping -> R.string.activity_sleeping
        BatteryActivity.Updating -> R.string.activity_updating
        BatteryActivity.Bypass -> R.string.activity_bypass
        null -> R.string.activity_unknown
    },
)

@Composable
fun WorkMode.label(): String = stringResource(labelRes)

/** For text built outside composition, e.g. app-wide messages. */
@get:StringRes
val WorkMode.labelRes: Int
    get() = when (this) {
        WorkMode.SelfConsumption -> R.string.mode_self_consumption
        WorkMode.AiOptimization -> R.string.mode_ai
        WorkMode.Manual -> R.string.mode_manual
        WorkMode.Ups -> R.string.mode_ups
        WorkMode.Passive -> R.string.mode_passive
    }
