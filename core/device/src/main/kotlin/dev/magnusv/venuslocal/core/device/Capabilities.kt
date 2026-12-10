package dev.magnusv.venuslocal.core.device

import dev.magnusv.venuslocal.core.device.setting.Setting
import dev.magnusv.venuslocal.core.device.setting.SettingId

/** Marker for anything a device can optionally do. */
interface Capability

/**
 * The set of features a specific device supports. A feature that isn't listed simply doesn't show up
 * in the UI; there is no "unsupported" state to handle in screens.
 */
class Capabilities(
    val features: List<Capability>,
    val settings: List<Setting<*>>,
) {
    inline fun <reified T : Capability> get(): T? = features.firstNotNullOfOrNull { it as? T }

    inline fun <reified T : Capability> has(): Boolean = get<T>() != null

    fun setting(id: SettingId): Setting<*>? = settings.firstOrNull { it.id == id }

    inline fun <reified S : Setting<*>> settingOf(id: SettingId): S? = setting(id) as? S

    companion object {
        val None = Capabilities(emptyList(), emptyList())
    }
}
