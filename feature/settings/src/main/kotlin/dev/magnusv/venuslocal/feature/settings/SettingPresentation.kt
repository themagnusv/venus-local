package dev.magnusv.venuslocal.feature.settings

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SolarPower
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.ui.graphics.vector.ImageVector
import dev.magnusv.venuslocal.core.device.setting.SettingId

/** How a well-known setting is shown. Placement on screen is decided by [SettingsLayout]. */
internal enum class SettingPresentation(
    val id: SettingId,
    @StringRes val title: Int,
    @StringRes val description: Int?,
    val icon: ImageVector?,
    /** Turning this off needs a confirmation explaining the consequence. */
    val confirmOff: Pair<Int, Int>? = null,
) {
    Backup(
        SettingId.BackupPower, R.string.setting_backup, R.string.setting_backup_desc, Icons.Rounded.Power,
        confirmOff = R.string.confirm_backup_title to R.string.confirm_backup_body,
    ),
    Dod(SettingId.DepthOfDischarge, R.string.setting_dod, R.string.setting_dod_desc, Icons.Rounded.BatteryChargingFull),

    PowerClass(SettingId.PowerClass, R.string.setting_power_class, R.string.setting_power_class_desc, Icons.Rounded.Upload),
    MaxDischarge(SettingId.MaxDischargePower, R.string.setting_max_discharge, R.string.setting_max_discharge_desc, Icons.Rounded.Upload),
    MaxCharge(SettingId.MaxChargePower, R.string.setting_max_charge, R.string.setting_max_charge_desc, Icons.Rounded.Download),
    Peak(SettingId.PeakShaving, R.string.setting_peak, R.string.setting_peak_desc, Icons.Rounded.Compress),
    PeakLimit(SettingId.PeakShavingLimit, R.string.setting_peak_limit, null, Icons.Rounded.Speed),
    Offset(SettingId.GridTargetOffset, R.string.setting_offset, R.string.setting_offset_desc, Icons.Rounded.Tune),
    Surplus(SettingId.SurplusFeedIn, R.string.setting_surplus, R.string.setting_surplus_desc, Icons.Rounded.SolarPower),

    Led(SettingId.LedLight, R.string.setting_led, R.string.setting_led_desc, Icons.Rounded.Lightbulb),
    Bluetooth(
        SettingId.Bluetooth, R.string.setting_bluetooth, R.string.setting_bluetooth_desc, Icons.Rounded.Bluetooth,
        confirmOff = R.string.confirm_bluetooth_title to R.string.confirm_bluetooth_body,
    ),
    LocalApi(
        SettingId.LocalApi, R.string.setting_local_api, R.string.setting_local_api_desc, Icons.Rounded.Router,
        confirmOff = R.string.confirm_local_api_title to R.string.confirm_local_api_body,
    ),
    LocalApiPort(SettingId.LocalApiPort, R.string.setting_local_api_port, R.string.setting_local_api_port_desc, Icons.Rounded.SettingsEthernet),
    ;

    companion object {
        private val byId = entries.associateBy { it.id }
        fun of(id: SettingId) = byId[id]
    }
}
