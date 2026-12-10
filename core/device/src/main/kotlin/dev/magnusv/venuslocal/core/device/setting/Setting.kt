package dev.magnusv.venuslocal.core.device.setting

import kotlinx.coroutines.flow.StateFlow

/**
 * A single adjustable value. Drivers publish the settings their hardware has; the settings screen
 * renders whatever is present, so new hardware needs no UI work for the common shapes.
 *
 * [value] is null while unknown (e.g. config link not open yet). Some devices accept a value but
 * can't report it back; for those [readable] is false and [value] shows the last value we sent.
 */
sealed interface Setting<T> {
    val id: SettingId

    /** The driver's own name for a setting that isn't one of [SettingId.wellKnown]; UIs use theirs for the rest. */
    val title: String? get() = null

    val value: StateFlow<T?>
    val readable: Boolean

    suspend fun set(value: T): Result<Unit>
}

interface ToggleSetting : Setting<Boolean>

interface NumberSetting : Setting<Int> {
    val range: IntRange
    val step: Int
    val unit: SettingUnit
}

interface ChoiceSetting : Setting<Int> {
    val options: List<Int>
    val unit: SettingUnit

    /** Display name for options that aren't plain numbers (e.g. product names). Null = show the number. */
    fun label(option: Int): String? = null
}

enum class SettingUnit { Watts, Percent, None }
