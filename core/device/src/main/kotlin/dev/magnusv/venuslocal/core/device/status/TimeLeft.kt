package dev.magnusv.venuslocal.core.device.status

import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.deliveredPower
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToLong

/**
 * How long until the battery stops on its own: discharging, when it reaches its reserve
 * (100% − depth of discharge); charging, when it's full.
 */
sealed interface TimeLeft {
    data class UntilReserve(val duration: Duration, val reservePercent: Int) : TimeLeft
    data class AtReserve(val reservePercent: Int) : TimeLeft
    data class UntilFull(val duration: Duration) : TimeLeft

    companion object {
        /** Below this the battery is idling, and a division would promise days. */
        const val MIN_WATTS = 20.0

        /**
         * The estimate for a new [status], fed into [rate] (one per battery, given every status in
         * order). [depthOfDischarge] is the reserve setting's value; null when unknown.
         */
        fun of(status: BatteryStatus, depthOfDischarge: Int?, rate: EnergyRate): TimeLeft? {
            // In bypass the grid feeds the house directly and the battery isn't running down.
            if (status.activity == BatteryActivity.Bypass || status.activity == BatteryActivity.Sleeping) return null
            val capacity = status.capacity?.wattHours
            // Cell-side power includes conversion losses, so it's what actually moves the stored energy.
            val power = (status.batteryPower ?: status.deliveredPower())?.watts?.toDouble()
            val stored = status.storedEnergy?.wattHours?.toDouble() ?: capacity?.let { it * status.stateOfCharge / 100.0 }
            val watts = if (power == null || stored == null) null else rate.add(status.timestamp, power, stored)
            return estimate(status.stateOfCharge, capacity, status.storedEnergy?.wattHours, depthOfDischarge?.let { 100 - it }, watts)
        }

        /**
         * [rateWatts] is the steady rate the stored energy changes at: positive while charging,
         * negative while discharging. Null when there's nothing sensible to say.
         * [storedWh] is preferred over [stateOfCharge] when the device reports it, as it's finer grained.
         */
        fun estimate(stateOfCharge: Int, capacityWh: Long?, storedWh: Long?, reservePercent: Int?, rateWatts: Double?): TimeLeft? {
            if (capacityWh == null || capacityWh <= 0 || rateWatts == null || abs(rateWatts) < MIN_WATTS) return null
            val stored = storedWh ?: (capacityWh * stateOfCharge / 100)
            if (rateWatts > 0) {
                val missing = capacityWh - stored
                if (stateOfCharge >= 100 || missing <= 0) return null
                return UntilFull(hours(missing / rateWatts))
            }
            val reserve = reservePercent ?: return null
            if (stateOfCharge <= reserve) return AtReserve(reserve)
            val usable = stored - capacityWh * reserve / 100
            if (usable <= 0) return AtReserve(reserve)
            return UntilReserve(hours(usable / -rateWatts), reserve)
        }

        /** Coarser steps for longer times, so the shown value doesn't flicker: 15 min above 2 h, 10 above 1 h, else 5. */
        fun rounded(duration: Duration): Duration {
            val step = when {
                duration >= Duration.ofHours(2) -> 15L
                duration >= Duration.ofHours(1) -> 10L
                else -> 5L
            }
            val minutes = ((duration.toMinutes() + step / 2) / step * step).coerceAtLeast(step)
            return Duration.ofMinutes(minutes)
        }

        private fun hours(h: Double) = Duration.ofSeconds((h * 3600).roundToLong())
    }
}

/**
 * The steady rate the battery's stored energy changes at, in watts (positive = charging).
 * Preferably measured from how fast the stored energy actually moved over the last half hour: that
 * includes conversion losses, evens out appliances switching on and off, and is in the same units
 * as the level it's counted against (the battery's percentage isn't exactly power × time). Until
 * there's enough of that history, a slow running average of the power. A change of direction resets it.
 */
class EnergyRate(
    private val window: Duration = Duration.ofMinutes(30),
    private val minSpan: Duration = Duration.ofMinutes(10),
    private val smoothing: Duration = Duration.ofMinutes(20),
) {
    private val energy = ArrayDeque<Pair<Instant, Double>>()
    private var average: Double? = null
    private var lastAt: Instant? = null

    /** [powerWatts]: positive = charging, negative = discharging. [storedWh]: energy in the battery now. */
    @Synchronized
    fun add(at: Instant, powerWatts: Double, storedWh: Double): Double? {
        val previous = lastAt
        if (previous != null && !at.isAfter(previous)) return current()
        val avg = average
        if (abs(powerWatts) < TimeLeft.MIN_WATTS || (avg != null && avg * powerWatts < 0)) {
            energy.clear(); average = null; lastAt = at
            return null
        }
        average = if (avg == null || previous == null) powerWatts else {
            val k = 1 - exp(-Duration.between(previous, at).toMillis().toDouble() / smoothing.toMillis())
            avg + k * (powerWatts - avg)
        }
        lastAt = at
        energy.addLast(at to storedWh)
        while (energy.size > 2 && Duration.between(energy.first().first, at) > window) energy.removeFirst()
        return current()
    }

    private fun current(): Double? {
        val avg = average ?: return null
        val first = energy.firstOrNull() ?: return avg
        if (Duration.between(first.first, energy.last().first) < minSpan) return avg
        val slope = slopeWhPerHour()
        // Too little movement yet for the coarse level readings (same direction, clearly non-zero): keep the average.
        return if (slope * avg > 0 && abs(slope) >= TimeLeft.MIN_WATTS) slope else avg
    }

    /** Least-squares slope of stored energy over time, in Wh per hour. */
    private fun slopeWhPerHour(): Double {
        val t0 = energy.first().first
        val xs = energy.map { Duration.between(t0, it.first).toMillis() / 3_600_000.0 }
        val ys = energy.map { it.second }
        val mx = xs.average()
        val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        if (sxx == 0.0) return 0.0
        return xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx
    }

    companion object {
        private val perDevice = ConcurrentHashMap<String, EnergyRate>()

        /** One per battery for the life of the process, so leaving and reopening a screen keeps the history. */
        fun of(deviceId: String): EnergyRate = perDevice.getOrPut(deviceId) { EnergyRate() }
    }
}
