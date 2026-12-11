package dev.magnusv.venuslocal.core.model

/** Energy in watt-hours. */
@JvmInline
value class Energy(val wattHours: Long) : Comparable<Energy> {
    override fun compareTo(other: Energy) = wattHours.compareTo(other.wattHours)

    val kWh: Double get() = wattHours / 1000.0

    companion object {
        val Zero = Energy(0)
    }
}

val Int.Wh: Energy get() = Energy(toLong())
val Long.Wh: Energy get() = Energy(this)
