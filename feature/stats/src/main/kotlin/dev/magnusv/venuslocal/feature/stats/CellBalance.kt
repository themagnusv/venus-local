package dev.magnusv.venuslocal.feature.stats

import kotlin.math.abs

/**
 * Whether a LiFePO4 pack's cells are in step. In the middle of the charge range healthy cells sit
 * within a few tens of mV of each other; near full or empty, and under heavy current, small
 * differences in charge show as much larger voltage gaps (and near full is where the BMS balances
 * them), so the limits are wider there.
 */
internal object CellBalance {
    enum class State { Good, Watch, Off }

    /** [watchMv] and [offMv] are limits for the gap between the highest and the lowest cell. */
    data class Limits(val watchMv: Int, val offMv: Int, val atEdge: Boolean)

    fun limits(soc: Int?, currentA: Double?): Limits {
        val edge = soc == null || soc >= FULL_SOC || soc <= EMPTY_SOC || abs(currentA ?: 0.0) >= HEAVY_CURRENT_A
        return if (edge) Limits(EDGE_WATCH_MV, EDGE_OFF_MV, atEdge = true) else Limits(MID_WATCH_MV, MID_OFF_MV, atEdge = false)
    }

    fun pack(spreadMv: Int, limits: Limits): State = when {
        spreadMv >= limits.offMv -> State.Off
        spreadMv >= limits.watchMv -> State.Watch
        else -> State.Good
    }

    /** A single cell, by how far it sits from the average: half the pack limits, since a gap has two sides. */
    fun cell(deviationMv: Double, limits: Limits): State = when {
        abs(deviationMv) >= limits.offMv / 2.0 -> State.Off
        abs(deviationMv) >= limits.watchMv / 2.0 -> State.Watch
        else -> State.Good
    }

    const val MID_WATCH_MV = 100
    private const val MID_OFF_MV = 200
    private const val EDGE_WATCH_MV = 200
    private const val EDGE_OFF_MV = 350
    private const val FULL_SOC = 95
    private const val EMPTY_SOC = 10
    private const val HEAVY_CURRENT_A = 10.0
}
