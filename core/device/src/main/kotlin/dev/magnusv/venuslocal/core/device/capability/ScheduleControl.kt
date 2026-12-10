package dev.magnusv.venuslocal.core.device.capability

import dev.magnusv.venuslocal.core.device.Capability
import dev.magnusv.venuslocal.core.model.ScheduleLimits
import dev.magnusv.venuslocal.core.model.ScheduleRule
import kotlinx.coroutines.flow.StateFlow

/** The manual-mode rule list. */
interface ScheduleControl : Capability {
    /** Live: power ranges follow the device's current limits. */
    val limits: StateFlow<ScheduleLimits>

    /** Null until loaded. */
    val rules: StateFlow<List<ScheduleRule>?>

    suspend fun reload(): Result<Unit>

    /** Creates or replaces the rule stored in [ScheduleRule.slot]. */
    suspend fun save(rule: ScheduleRule): Result<Unit>

    suspend fun delete(slot: Int): Result<Unit>

    /** A slot that isn't in use yet, or null when the schedule is full. */
    fun freeSlot(): Int?
}
