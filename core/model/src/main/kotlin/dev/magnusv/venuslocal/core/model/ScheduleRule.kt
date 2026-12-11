package dev.magnusv.venuslocal.core.model

import java.time.DayOfWeek
import java.time.LocalTime

/**
 * One time window of the manual schedule.
 *
 * [slot] is the device's storage index; it is stable across edits so a rule can be rewritten in place.
 * [end] may be earlier than [start] only if the device supports windows crossing midnight; drivers
 * report that through [ScheduleLimits.allowsOvernight].
 */
data class ScheduleRule(
    val slot: Int,
    val start: LocalTime,
    val end: LocalTime,
    val days: Set<DayOfWeek>,
    val action: ScheduleAction,
    val power: Power,
    val enabled: Boolean,
)

enum class ScheduleAction {
    Charge,
    Discharge,
    /** Behave like self-consumption inside the window; power is ignored. */
    SelfConsumption,
}

data class ScheduleLimits(
    val maxRules: Int,
    /** Allowed rule power when charging; follows the device's current charging limit. */
    val chargePower: IntRange,
    /** Allowed rule power when discharging; follows the device's current output limit. */
    val dischargePower: IntRange,
    val powerStep: Int,
    val actions: Set<ScheduleAction>,
    val allowsOvernight: Boolean,
) {
    fun powerRange(action: ScheduleAction): IntRange = when (action) {
        ScheduleAction.Charge -> chargePower
        ScheduleAction.Discharge -> dischargePower
        ScheduleAction.SelfConsumption -> IntRange.EMPTY
    }
}
