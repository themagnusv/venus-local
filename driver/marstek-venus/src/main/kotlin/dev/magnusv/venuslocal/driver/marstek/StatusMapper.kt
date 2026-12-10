package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.Energy
import dev.magnusv.venuslocal.core.model.EnergyTotals
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.openapi.BatteryDto
import dev.magnusv.venuslocal.driver.marstek.openapi.EsModeDto
import dev.magnusv.venuslocal.driver.marstek.openapi.EsStatusDto
import java.time.Instant
import kotlin.math.abs

/** Latest Wi-Fi readings; each part refreshes on its own cadence. */
@kotlinx.serialization.Serializable
internal data class WifiSnapshot(
    val status: EsStatusDto? = null,
    val mode: EsModeDto? = null,
    val battery: BatteryDto? = null,
    /** When this was read (epoch millis); older snapshots come from the on-device cache. */
    val readAt: Long = System.currentTimeMillis(),
)

/**
 * Merges Wi-Fi and Bluetooth readings into one [BatteryStatus]. Bluetooth is more detailed, Wi-Fi
 * is always there; for each field the better source that has a value wins.
 */
internal object StatusMapper {
    private const val IDLE_THRESHOLD_W = 15

    fun map(
        wifi: WifiSnapshot?,
        ble: RuntimeInfo?,
        model: VenusModel,
        now: Instant = Instant.now(),
        lastBluetooth: RuntimeInfo? = ble,
    ): BatteryStatus? {
        val soc = ble?.soc ?: wifi?.status?.soc ?: wifi?.mode?.soc ?: wifi?.battery?.soc ?: return null

        val ongrid = wifi?.status?.ongridPower ?: wifi?.mode?.ongridPower
        val offgrid = wifi?.status?.offgridPower ?: wifi?.mode?.offgridPower
        val gridPower = ble?.gridPower ?: ongrid
        val backupPower = ble?.backupLoadPower ?: offgrid
        // The battery delivers to both the grid side and the backup socket.
        val batteryPower = ble?.batteryPower ?: ongrid?.let { -(it + (offgrid ?: 0)) }

        return BatteryStatus(
            timestamp = if (ble != null) now else wifi?.readAt?.let(Instant::ofEpochMilli) ?: now,
            stateOfCharge = soc,
            activity = activity(ble?.inverterState, batteryPower, backupPower, gridPower),
            // Bluetooth first like the level itself: during a Bluetooth session Wi-Fi isn't polled and would be stale.
            storedEnergy = (ble?.remainingEnergyWh?.takeIf { it > 0 }?.toLong() ?: wifi?.battery?.remainingWh?.toLong())?.let(::Energy),
            capacity = (wifi?.battery?.ratedWh?.toLong() ?: wifi?.status?.capacityWh?.toLong() ?: model.capacityWh?.toLong())?.let(::Energy),
            batteryPower = batteryPower?.let(::Power),
            gridPower = gridPower?.let(::Power),
            backupPower = backupPower?.let(::Power),
            solarPower = if (model.hasSolar) (ble?.mpptPower?.sum() ?: wifi?.status?.pvPower)?.let(::Power) else null,
            temperatureCelsius = wifi?.battery?.temperature,
            // [ble] is only passed when it's live or newer than Wi-Fi, so it wins: during a Bluetooth
            // session Wi-Fi isn't polled and its mode would be stale. Wi-Fi fills in modes Bluetooth
            // has no code for (passive, UPS on newer firmware).
            workMode = ble?.workMode?.let(::workModeOf) ?: workMode(wifi?.mode?.mode),
            // Counters change slowly; a recent Bluetooth reading beats showing nothing.
            energy = energy(ble ?: lastBluetooth, wifi?.status),
        )
    }

    private fun activity(inverter: Int?, battery: Int?, backup: Int?, grid: Int?): BatteryActivity? {
        when (inverter) {
            0 -> return BatteryActivity.Sleeping
            2 -> return BatteryActivity.Charging
            3 -> return BatteryActivity.Discharging
            4 -> return BatteryActivity.Backup
            5 -> return BatteryActivity.Updating
            6 -> return BatteryActivity.Bypass
        }
        if (battery == null) return if (inverter == 1) BatteryActivity.Standby else null
        if ((backup ?: 0) > IDLE_THRESHOLD_W && abs(grid ?: 0) <= IDLE_THRESHOLD_W) return BatteryActivity.Backup
        return when {
            battery > IDLE_THRESHOLD_W -> BatteryActivity.Charging
            battery < -IDLE_THRESHOLD_W -> BatteryActivity.Discharging
            else -> BatteryActivity.Standby
        }
    }

    fun workMode(api: String?): WorkMode? = when (api?.lowercase()) {
        "auto" -> WorkMode.SelfConsumption
        "ai" -> WorkMode.AiOptimization
        "manual" -> WorkMode.Manual
        "passive" -> WorkMode.Passive
        "ups" -> WorkMode.Ups
        else -> null
    }

    private fun workModeOf(ble: Int): WorkMode? = when (ble) {
        0 -> WorkMode.SelfConsumption
        1 -> WorkMode.Manual
        5 -> WorkMode.AiOptimization
        else -> null
    }

    private fun energy(ble: RuntimeInfo?, wifi: EsStatusDto?): EnergyTotals? {
        val totals = EnergyTotals(
            chargedToday = ble?.chargedTodayWh?.let(::Energy),
            dischargedToday = ble?.dischargedTodayWh?.let(::Energy),
            chargedThisMonth = ble?.chargedMonthWh?.let(::Energy),
            dischargedThisMonth = ble?.dischargedMonthWh?.let(::Energy),
            chargedTotal = (ble?.chargedTotalWh ?: wifi?.totalGridInputWh)?.let(::Energy),
            dischargedTotal = (ble?.dischargedTotalWh ?: wifi?.totalGridOutputWh)?.let(::Energy),
        )
        return totals.takeUnless { it == EnergyTotals() }
    }
}
