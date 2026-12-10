package dev.magnusv.venuslocal.feature.settings

import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.Setting
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import java.time.LocalDateTime

/** Queues a new value for [setting]. The editors only ever pass a value of the setting's own kind. */
internal fun DeviceChanges.set(setting: Setting<*>, value: Any?) {
    when (setting) {
        is ToggleSetting -> submit(Change.SetToggle(setting.id, value as Boolean))
        is NumberSetting, is ChoiceSetting -> submit(Change.SetNumber(setting.id, value as Int))
    }
}

internal fun DeviceChanges.syncClock() {
    submit(Change.SetClock(LocalDateTime.now()))
}
