package dev.magnusv.venuslocal.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.format.quantity
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.core.model.Energy

/** "2.43 kWh · Standby 47%" card with a charge bar, the first thing on the dashboard. */
@Composable
fun BatteryHero(
    stored: Energy?,
    stateOfCharge: Int,
    statusLabel: String,
    caption: String?,
    modifier: Modifier = Modifier,
    /** Small line under the status, e.g. how long until the battery is full or reaches its reserve. */
    detail: String? = null,
    /** +1 charging, −1 discharging, 0 still: the bar takes the colour of what the battery is doing. */
    flow: Int = 0,
) {
    val fraction by animateFloatAsState(stateOfCharge / 100f, tween(900), label = "soc")
    val fill by animateColorAsState(flowColor(flow), tween(MOTION_MILLIS), label = "fill")
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    if (stored != null) QuantityText(stored.quantity(), MaterialTheme.typography.displayLarge)
                    else Text("$stateOfCharge%", style = MaterialTheme.typography.displayLarge)
                    if (caption != null) {
                        Text(caption, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // Shorter than the number beside it, so the extra line doesn't change the card's height.
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 8.dp)) {
                    Text(
                        "$statusLabel  $stateOfCharge%",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Always takes its line, so the status above doesn't shift as the detail comes and goes.
                    Text(detail.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = 1)
                }
            }
            val track = MaterialTheme.colorScheme.surfaceVariant
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(track, cornerRadius = r)
                drawRoundRect(fill, size = Size(size.width * fraction.coerceIn(0f, 1f), size.height), cornerRadius = r)
            }
        }
    }
}

/** +1 charging, −1 discharging (also into the backup socket), 0 still or passing the grid through. */
fun BatteryActivity.flow(): Int = when (this) {
    BatteryActivity.Charging -> 1
    BatteryActivity.Discharging, BatteryActivity.Backup -> -1
    else -> 0
}

/** Green while charging, amber while discharging, cyan otherwise. */
fun flowColor(flow: Int): Color = when {
    flow > 0 -> EnergyColors.Charging
    flow < 0 -> EnergyColors.Discharging
    else -> EnergyColors.Idle
}

internal const val MOTION_MILLIS = 300

/**
 * The charge as a small ring with the percentage inside, like the light ring on the battery's front
 * panel. The same ring, larger, sits at the centre of the dashboard's power flow.
 */
@Composable
fun ChargeRing(stateOfCharge: Int, flow: Int, modifier: Modifier = Modifier) {
    val fraction by animateFloatAsState(stateOfCharge / 100f, tween(900), label = "soc")
    val color by animateColorAsState(flowColor(flow), tween(MOTION_MILLIS), label = "ring")
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawCircle(track, radius = size.minDimension / 2 - inset, style = Stroke(stroke))
            drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text("$stateOfCharge", style = MaterialTheme.typography.labelMedium)
    }
}
