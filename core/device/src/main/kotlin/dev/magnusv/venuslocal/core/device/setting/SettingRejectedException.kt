package dev.magnusv.venuslocal.core.device.setting

/** The device received the change but kept its previous value. */
class SettingRejectedException(val id: SettingId) : Exception("The device didn't apply $id")
