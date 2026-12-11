package dev.magnusv.venuslocal.core.device.capability

import dev.magnusv.venuslocal.core.device.Capability
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.WorkMode
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Duration

/** Run the battery at a fixed power for a while, then put it back in its normal mode. */
interface PassiveControl : Capability {
    /** Highest charge power the battery accepts right now. */
    val maxCharge: StateFlow<Power>

    /** Highest discharge power the battery delivers right now (often capped below its rating). */
    val maxDischarge: StateFlow<Power>

    /** The timed run in progress, or null. */
    val active: StateFlow<PassiveRun?>

    /** [power] positive = discharge to the house, negative = charge from the grid. */
    suspend fun run(power: Power, duration: Duration): Result<Unit>

    /** Ends the run early and puts the battery back in the mode it had before. */
    suspend fun stop(): Result<Unit>
}

/** A timed run. Times are epoch milliseconds. [restoreTo] is the mode to return to afterwards. */
data class PassiveRun(
    val power: Power,
    val startedAt: Long,
    val endsAt: Long,
    val restoreTo: WorkMode?,
)
