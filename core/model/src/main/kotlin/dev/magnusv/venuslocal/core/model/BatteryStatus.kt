package dev.magnusv.venuslocal.core.model

import java.time.Instant

/**
 * A live snapshot of the battery. Every field the device can't report is null, so the UI can hide
 * it instead of showing a misleading zero.
 *
 * Sign conventions:
 * - [batteryPower]: positive = charging, negative = discharging.
 * - [gridPower]: positive = the battery delivers to the house/grid, negative = it draws from the grid.
 */
data class BatteryStatus(
    val timestamp: Instant,
    val stateOfCharge: Int,
    val activity: BatteryActivity? = null,
    val storedEnergy: Energy? = null,
    val capacity: Energy? = null,
    val batteryPower: Power? = null,
    val gridPower: Power? = null,
    val backupPower: Power? = null,
    val solarPower: Power? = null,
    val temperatureCelsius: Double? = null,
    val workMode: WorkMode? = null,
    val energy: EnergyTotals? = null,
)

/**
 * Net power at the unit's own connections (grid side + backup socket): positive = taking power in
 * (charging), negative = delivering. What the vendor app shows; the same over every connection.
 * [BatteryStatus.batteryPower] is the cell-side value and also includes converter losses.
 */
fun BatteryStatus.deliveredPower(): Power? {
    if (gridPower == null && backupPower == null) return batteryPower
    return Power(-((gridPower?.watts ?: 0) + (backupPower?.watts ?: 0)))
}

data class EnergyTotals(
    val chargedToday: Energy? = null,
    val dischargedToday: Energy? = null,
    val chargedThisMonth: Energy? = null,
    val dischargedThisMonth: Energy? = null,
    val chargedTotal: Energy? = null,
    val dischargedTotal: Energy? = null,
)
