package dev.magnusv.venuslocal.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.Power
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.format.quantity
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.model.Power
import kotlin.math.abs

/**
 * Live energy flow around the battery. Each line animates in the direction energy actually moves
 * and goes quiet when nothing flows. A node is drawn only when the device reports that quantity.
 */
data class PowerFlowState(
    val stateOfCharge: Int,
    /** Positive: charging. Shown in the ring centre. */
    val battery: Power?,
    val batteryLabel: String,
    /** Positive: battery → grid/house. Negative: grid → battery. */
    val grid: Power?,
    /** Positive: battery → backup socket. */
    val backup: Power?,
    /** Positive: panels → battery. */
    val solar: Power?,
    val gridLabel: String,
    val backupLabel: String,
    val solarLabel: String,
    /** +1 charging, −1 discharging, 0 still: the colour of the charge ring. */
    val flow: Int = 0,
)

@Composable
fun PowerFlowDiagram(state: PowerFlowState, modifier: Modifier = Modifier, height: Dp = 296.dp) {
    val transition = rememberInfiniteTransition(label = "flow")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_600, easing = LinearEasing), RepeatMode.Restart),
        label = "phase",
    )
    val soc by animateFloatAsState(state.stateOfCharge / 100f, tween(900), label = "soc")
    val idle = MaterialTheme.colorScheme.outline
    val ring by animateColorAsState(flowColor(state.flow), tween(MOTION_MILLIS), label = "ring")

    BoxWithConstraints(modifier.fillMaxWidth().height(height)) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val ringRadius = minOf(w, h) * 0.22f
        // Node labels start at the top edge and the ring sits on the bottom one, so the diagram
        // carries no empty band above or below.
        val nodeY = with(LocalDensity.current) { (LABEL_HEIGHT + NODE / 2).toPx() }
        val battery = Offset(w * 0.5f, h - ringRadius - with(LocalDensity.current) { 8.dp.toPx() })
        val grid = Offset(w * 0.14f, nodeY)
        val backup = Offset(w * 0.86f, nodeY)
        val solar = Offset(w * 0.5f, nodeY)

        Canvas(Modifier.fillMaxSize()) {
            state.grid?.let { flowLine(grid, battery, ringRadius, it.watts, EnergyColors.Grid, idle, phase, towardsBattery = it.watts < 0) }
            state.backup?.let { flowLine(backup, battery, ringRadius, it.watts, EnergyColors.Backup, idle, phase, towardsBattery = false) }
            state.solar?.let { flowLine(solar, battery, ringRadius, it.watts, EnergyColors.Solar, idle, phase, towardsBattery = true) }
            socRing(battery, ringRadius, soc, idle, ring)
        }

        val density = LocalDensity.current
        fun Offset.dp(size: Dp) = with(density) { androidx.compose.ui.unit.DpOffset(x.toDp() - size / 2, y.toDp() - size / 2) }

        state.grid?.let { NodeBadge(Icons.Rounded.ElectricBolt, state.gridLabel, it, EnergyColors.Grid, grid.dp(NODE)) }
        state.backup?.let { NodeBadge(Icons.Rounded.Power, state.backupLabel, it, EnergyColors.Backup, backup.dp(NODE)) }
        state.solar?.let { NodeBadge(Icons.Rounded.WbSunny, state.solarLabel, it, EnergyColors.Solar, solar.dp(NODE)) }

        val ringSize = with(density) { (ringRadius * 2).toDp() }
        Column(
            Modifier.offset(battery.dp(ringSize).x, battery.dp(ringSize).y).size(ringSize),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(state.batteryLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            val battery = state.battery
            if (battery != null) QuantityText(battery.abs.quantity(), MaterialTheme.typography.displayMedium)
            else Text("${state.stateOfCharge}%", style = MaterialTheme.typography.displayMedium)
        }
    }
}

private val NODE = 56.dp
private val LABEL_EXTRA = 64.dp
/** Height of the label block above a node's circle. */
private val LABEL_HEIGHT = 52.dp
private const val ACTIVE_WATTS = 10

@Composable
private fun NodeBadge(icon: ImageVector, label: String, power: Power, color: Color, at: androidx.compose.ui.unit.DpOffset) {
    val active = abs(power.watts) >= ACTIVE_WATTS
    Column(
        Modifier.offset(at.x - LABEL_EXTRA / 2, at.y - LABEL_HEIGHT).width(NODE + LABEL_EXTRA),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        QuantityText(power.quantity(), MaterialTheme.typography.titleMedium, color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.size(NODE)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = if (active) color else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun DrawScope.flowLine(
    node: Offset,
    battery: Offset,
    ringRadius: Float,
    watts: Int,
    color: Color,
    idle: Color,
    phase: Float,
    towardsBattery: Boolean,
) {
    val start = node
    // Lines attach to the ring's outer edge: left/right side for side nodes, the top for centred ones.
    val gap = 10.dp.toPx()
    val end = when {
        node.x < battery.x - 1f -> Offset(battery.x - ringRadius - gap, battery.y)
        node.x > battery.x + 1f -> Offset(battery.x + ringRadius + gap, battery.y)
        else -> Offset(battery.x, battery.y - ringRadius - gap)
    }
    val control = Offset(node.x, end.y)
    val path = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(control.x, control.y, end.x, end.y)
    }
    val active = abs(watts) >= ACTIVE_WATTS
    drawPath(path, if (active) color.copy(alpha = 0.35f) else idle.copy(alpha = 0.5f), style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
    if (!active) return

    val measure = PathMeasure().apply { setPath(path, false) }
    val length = measure.length
    val visibleFrom = 34.dp.toPx() // keep dots off the node badge
    val visibleTo = length - 2.dp.toPx()
    val dots = 4
    for (i in 0 until dots) {
        var t = (phase + i.toFloat() / dots) % 1f
        if (towardsBattery.not()) t = 1f - t
        val distance = t * length
        if (distance !in visibleFrom..visibleTo) continue
        drawCircle(color, radius = 4.dp.toPx(), center = measure.getPosition(distance))
    }
}

/** The charge as a ring, like the light ring on the battery's front panel. */
private fun DrawScope.socRing(center: Offset, radius: Float, soc: Float, track: Color, color: Color) {
    val stroke = 10.dp.toPx()
    drawCircle(track.copy(alpha = 0.6f), radius, center, style = Stroke(stroke))
    drawArc(
        color = color,
        startAngle = -90f,
        sweepAngle = 360f * soc.coerceIn(0f, 1f),
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = androidx.compose.ui.geometry.Size(radius * 2, radius * 2),
        style = Stroke(stroke, cap = StrokeCap.Round),
    )
}
