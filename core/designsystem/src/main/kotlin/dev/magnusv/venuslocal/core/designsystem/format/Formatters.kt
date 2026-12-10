package dev.magnusv.venuslocal.core.designsystem.format

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.magnusv.venuslocal.core.designsystem.R
import dev.magnusv.venuslocal.core.model.Energy
import dev.magnusv.venuslocal.core.model.Power
import java.util.Locale
import kotlin.math.abs

enum class Unit(val label: Int) {
    Watt(R.string.unit_w),
    KiloWatt(R.string.unit_kw),
    WattHour(R.string.unit_wh),
    KiloWattHour(R.string.unit_kwh),
    Volt(R.string.unit_v),
    MilliVolt(R.string.unit_mv),
    Ampere(R.string.unit_a),
    Celsius(R.string.unit_celsius),
    Dbm(R.string.unit_dbm),
    Percent(R.string.unit_percent),
}

/** Number + unit, kept apart so the unit can be styled smaller and translated ("W" / "Вт"). */
data class Quantity(val value: String, val unit: Unit)

@Composable
fun Unit.text(): String = stringResource(label)

fun Power.quantity(signed: Boolean = false): Quantity {
    val w = if (signed) watts else abs(watts)
    return if (abs(w) >= 10_000) Quantity(String.format(Locale.getDefault(), "%.1f", w / 1000.0), Unit.KiloWatt)
    else Quantity(w.toString(), Unit.Watt)
}

fun Energy.quantity(): Quantity = when {
    wattHours >= 100_000 -> Quantity(String.format(Locale.getDefault(), "%.0f", kWh), Unit.KiloWattHour)
    wattHours >= 1_000 -> Quantity(String.format(Locale.getDefault(), "%.2f", kWh), Unit.KiloWattHour)
    else -> Quantity(wattHours.toString(), Unit.WattHour)
}

fun Energy.kWhText(): String = String.format(Locale.getDefault(), "%.2f", kWh)

/** "800 W" / "800 Вт". */
@Composable
fun wattsLabel(watts: Int): String = "$watts ${Unit.Watt.text()}"
