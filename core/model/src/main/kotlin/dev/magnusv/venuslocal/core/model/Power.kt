package dev.magnusv.venuslocal.core.model

/** Electrical power in watts. Sign meaning is documented on each field that carries it. */
@JvmInline
value class Power(val watts: Int) : Comparable<Power> {
    override fun compareTo(other: Power) = watts.compareTo(other.watts)

    val abs: Power get() = Power(kotlin.math.abs(watts))

    companion object {
        val Zero = Power(0)
    }
}

val Int.W: Power get() = Power(this)
