package dev.magnusv.venuslocal.feature.settings

import androidx.annotation.StringRes
import dev.magnusv.venuslocal.core.device.setting.SettingId

/**
 * The settings screen, top to bottom, in the same order as the vendor app so it feels familiar.
 * Entries the connected battery doesn't support are skipped automatically.
 */
internal sealed interface SettingsEntry {
    data class Value(val id: SettingId) : SettingsEntry
    data object Wifi : SettingsEntry
    data object Mode : SettingsEntry
    data object Time : SettingsEntry
    data object GridLimit : SettingsEntry
    data object Details : SettingsEntry
    data object Firmware : SettingsEntry
    data object About : SettingsEntry
    data object Statistics : SettingsEntry
    data object LiveLog : SettingsEntry
    data object HomeServer : SettingsEntry
}

internal data class SettingsSection(@StringRes val title: Int?, val entries: List<SettingsEntry>)

internal val SETTINGS_LAYOUT = listOf(
    SettingsSection(
        title = null,
        entries = listOf(
            SettingsEntry.Wifi,
            SettingsEntry.Mode,
            SettingsEntry.Time,
            SettingsEntry.Value(SettingId.BackupPower),
            SettingsEntry.Value(SettingId.Bluetooth),
            SettingsEntry.Value(SettingId.LedLight),
            SettingsEntry.GridLimit,
            SettingsEntry.Value(SettingId.DepthOfDischarge),
            SettingsEntry.Value(SettingId.LocalApi),
            SettingsEntry.Value(SettingId.LocalApiPort),
            SettingsEntry.Statistics,
        ),
    ),
    SettingsSection(title = R.string.group_backend, entries = listOf(SettingsEntry.HomeServer, SettingsEntry.LiveLog)),
    // Not shown by the vendor app on every model, but supported by the hardware.
    SettingsSection(
        title = R.string.group_advanced,
        entries = listOf(
            SettingsEntry.Value(SettingId.GridTargetOffset),
            SettingsEntry.Value(SettingId.PeakShaving),
            SettingsEntry.Value(SettingId.PeakShavingLimit),
            SettingsEntry.Value(SettingId.SurplusFeedIn),
        ),
    ),
    SettingsSection(title = R.string.group_about, entries = listOf(SettingsEntry.Details, SettingsEntry.Firmware, SettingsEntry.About)),
)

/** Settings shown on the Grid power limit screen. */
internal val GRID_LIMIT_SETTINGS = listOf(SettingId.MaxChargePower, SettingId.PowerClass, SettingId.MaxDischargePower)

/** Settings with a place of their own; anything else a battery offers goes under "Other settings". */
internal val PLACED_SETTINGS: Set<SettingId> =
    SETTINGS_LAYOUT.flatMap { it.entries }.filterIsInstance<SettingsEntry.Value>().map { it.id }.toSet() +
        GRID_LIMIT_SETTINGS + SettingId.UpsChargePower

/** Settings that cap what the battery feeds into the house; the plug-in rules note goes with them. */
internal val OUTPUT_LIMIT_SETTINGS = listOf(SettingId.PowerClass, SettingId.MaxDischargePower)
