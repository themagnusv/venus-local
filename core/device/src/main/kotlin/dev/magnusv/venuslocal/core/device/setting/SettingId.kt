package dev.magnusv.venuslocal.core.device.setting

/**
 * Identifies a setting. The well-known ones below get titles, explanations, icons and a place in
 * every UI (app, web, Home Assistant), so every driver that publishes e.g. [DepthOfDischarge] gets the
 * same polished presentation. A driver can also publish settings of its own under any other [name]
 * with a [Setting.title]; those show up with a plain generic presentation until they become well-known.
 */
@JvmInline
value class SettingId(val name: String) {
    override fun toString() = name

    companion object {
        val BackupPower = SettingId("BackupPower")
        val LedLight = SettingId("LedLight")
        val Bluetooth = SettingId("Bluetooth")
        val DepthOfDischarge = SettingId("DepthOfDischarge")
        val MaxChargePower = SettingId("MaxChargePower")
        val MaxDischargePower = SettingId("MaxDischargePower")
        val PowerClass = SettingId("PowerClass")
        val PeakShaving = SettingId("PeakShaving")
        val PeakShavingLimit = SettingId("PeakShavingLimit")
        val GridTargetOffset = SettingId("GridTargetOffset")
        val SurplusFeedIn = SettingId("SurplusFeedIn")
        val LocalApi = SettingId("LocalApi")
        val LocalApiPort = SettingId("LocalApiPort")
        val UpsChargePower = SettingId("UpsChargePower")

        val wellKnown = listOf(
            BackupPower, LedLight, Bluetooth, DepthOfDischarge, MaxChargePower, MaxDischargePower, PowerClass,
            PeakShaving, PeakShavingLimit, GridTargetOffset, SurplusFeedIn, LocalApi, LocalApiPort, UpsChargePower,
        )
    }
}
