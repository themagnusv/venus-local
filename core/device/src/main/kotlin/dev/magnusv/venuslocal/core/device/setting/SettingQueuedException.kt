package dev.magnusv.venuslocal.core.device.setting

/** The device can't be reached for this change right now; it will be applied as soon as it can. */
class SettingQueuedException(val id: SettingId) : Exception("$id will be applied once the device is reachable")
