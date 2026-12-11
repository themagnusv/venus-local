package dev.magnusv.venuslocal.feature.stats

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.magnusv.venuslocal.core.designsystem.theme.VenusText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** One line on a [LineChart]; null values break the line (no data). */
internal data class Series(val label: String, val color: Color, val values: List<Double?>, val fill: Boolean = false)

/** A label on the time axis at [at] (0 = left edge, 1 = right edge). */
internal data class Tick(val at: Float, val label: String)

/** One slot of a mirrored bar chart: [up] above the axis, [down] below it. */
internal data class BarSlot(val label: String, val up: Double, val down: Double, val title: String = label)

/**
 * Round tick values covering [min]..[max] (steps of 1, 2, 2.5 or 5 × 10ⁿ), so the Y axis reads
 * 0 / 250 / 500 instead of 0 / 237 / 474.
 */
internal fun niceTicks(min: Double, max: Double, count: Int = 5): List<Double> {
    var lo = min
    var hi = max
    if (hi - lo < 1e-9) {
        val pad = max(abs(hi) * 0.1, 1.0)
        lo -= pad; hi += pad
    }
    val step = niceStep((hi - lo) / count)
    val first = floor(lo / step) * step
    val last = ceil(hi / step) * step
    val n = ((last - first) / step).roundToInt()
    return (0..n).map { first + it * step }
}

internal fun niceStep(raw: Double): Double {
    val magnitude = 10.0.pow(floor(log10(raw)))
    val norm = raw / magnitude
    val nice = when {
        norm <= 1.0 -> 1.0
        norm <= 2.0 -> 2.0
        norm <= 2.5 -> 2.5
        norm <= 5.0 -> 5.0
        else -> 10.0
    }
    return nice * magnitude
}

/** Decimals the ticks need to read exactly, e.g. 1 for steps of 0.5 or 2.5. */
internal fun decimalsFor(ticks: List<Double>): Int {
    if (ticks.size < 2) return 0
    val step = abs(ticks[1] - ticks[0])
    return (0..2).firstOrNull { d -> 10.0.pow(d).let { f -> abs(step * f - (step * f).roundToInt()) < 1e-6 } } ?: 2
}

internal fun formatNumber(value: Double, decimals: Int, locale: Locale = Locale.getDefault()): String =
    String.format(locale, "%.${decimals}f", value).let { if (it == "-0" || it.matches(Regex("-0[.,]0+"))) it.removePrefix("-") else it }

/**
 * Lines over time on one Y axis with round ticks and its unit on top. Touch or drag to read exact
 * values at a moment; the chart draws itself in from the left when new data arrives.
 * [slotLabel] names a slot in the tooltip (its time). All series share one unit: two quantities
 * with different units get two charts, never a second axis.
 */
@Composable
internal fun LineChart(
    series: List<Series>,
    unit: String,
    ticks: List<Tick>,
    slotLabel: (Int) -> String,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Double>? = null,
    decimals: Int? = null,
    height: Dp = 200.dp,
    /** Dashed reference lines, e.g. signal quality thresholds. */
    guides: List<Double> = emptyList(),
) {
    val measurer = rememberTextMeasurer()
    val colors = ChartColors.current()
    val known = series.flatMap { it.values.filterNotNull() }
    val yTicks = remember(known, range) {
        when {
            range != null -> niceTicks(range.start, range.endInclusive).filter { it >= range.start - 1e-9 && it <= range.endInclusive + 1e-9 }
            known.isEmpty() -> niceTicks(0.0, 1.0)
            else -> niceTicks(known.min(), known.max())
        }
    }
    val lo = range?.start ?: yTicks.first()
    val hi = range?.endInclusive ?: yTicks.last()
    val digits = decimalsFor(yTicks)
    val valueDigits = decimals ?: max(digits, 1)
    val count = series.maxOfOrNull { it.values.size } ?: 0
    var selected by remember(series.map { it.values }) { mutableStateOf<Int?>(null) }
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(series.map { it.values }) {
        reveal.snapTo(0f)
        reveal.animateTo(1f, tween(REVEAL_MILLIS, easing = FastOutSlowInEasing))
    }

    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(count) {
                    detectTapGestures { p -> selected = slotAt(p.x, size.width.toFloat(), gutter(measurer, yTicks, digits, unit), count)?.takeUnless { it == selected } }
                }
                .pointerInput(count) {
                    detectHorizontalDragGestures(onDragEnd = {}) { change, _ ->
                        selected = slotAt(change.position.x, size.width.toFloat(), gutter(measurer, yTicks, digits, unit), count)
                    }
                },
        ) {
            val left = gutter(measurer, yTicks, digits, unit).toPx()
            val top = UNIT_ROOM.toPx()
            val bottom = size.height - X_LABEL_ROOM.toPx()
            val plot = PlotArea(left, top, size.width, bottom)
            fun y(v: Double) = plot.bottom - ((v.coerceIn(lo, hi) - lo) / (hi - lo).coerceAtLeast(1e-9) * plot.height).toFloat()
            fun x(i: Int) = plot.left + (i + 0.5f) / count.coerceAtLeast(1) * plot.width

            drawYAxis(measurer, colors, yTicks.filter { it in lo..hi }, digits, unit, plot) { y(it) }
            guides.filter { it in lo..hi }.forEach { g ->
                drawLine(colors.guide, Offset(plot.left, y(g)), Offset(plot.right, y(g)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f)))
            }
            drawXAxis(measurer, colors, ticks, plot)
            if (count == 0) return@Canvas

            clipRect(right = plot.left + plot.width * reveal.value) {
                series.forEach { s ->
                    val segments = segments(s.values)
                    if (s.fill) segments.forEach { seg ->
                        val area = Path().apply {
                            moveTo(x(seg.first()), plot.bottom)
                            seg.forEach { i -> lineTo(x(i), y(s.values[i]!!)) }
                            lineTo(x(seg.last()), plot.bottom)
                            close()
                        }
                        drawPath(area, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.28f), s.color.copy(alpha = 0f)), plot.top, plot.bottom))
                    }
                    segments.forEach { seg ->
                        if (seg.size == 1) {
                            drawCircle(s.color, 2.5.dp.toPx(), Offset(x(seg[0]), y(s.values[seg[0]]!!)))
                        } else {
                            val line = Path().apply {
                                seg.forEachIndexed { k, i -> if (k == 0) moveTo(x(i), y(s.values[i]!!)) else lineTo(x(i), y(s.values[i]!!)) }
                            }
                            drawPath(line, s.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                }
            }

            val sel = selected?.takeIf { it in 0 until count } ?: return@Canvas
            val cx = x(sel)
            drawLine(colors.cursor, Offset(cx, plot.top), Offset(cx, plot.bottom), 1.dp.toPx())
            val rows = series.mapNotNull { s ->
                val v = s.values.getOrNull(sel) ?: return@mapNotNull null
                drawCircle(colors.surface, 6.dp.toPx(), Offset(cx, y(v)))
                drawCircle(s.color, 4.dp.toPx(), Offset(cx, y(v)))
                TooltipRow(s.color, if (series.size > 1) s.label else null, "${formatNumber(v, if (abs(v) >= 100) 0 else valueDigits)} $unit")
            }
            drawTooltip(measurer, colors, slotLabel(sel), rows.ifEmpty { listOf(TooltipRow(null, null, "—")) }, cx, plot)
        }
        if (series.size > 1) Legend(series.map { it.label to it.color })
    }
}

/**
 * Mirrored bars: what came in above the axis, what went out below, on one Y axis with its unit.
 * Touch a bar to read both values. Bars grow in when new data arrives.
 */
@Composable
internal fun MirroredBarChart(
    slots: List<BarSlot>,
    upColor: Color,
    downColor: Color,
    upLabel: String,
    downLabel: String,
    format: (Double) -> Pair<String, String>,
    modifier: Modifier = Modifier,
    height: Dp = 220.dp,
) {
    val measurer = rememberTextMeasurer()
    val colors = ChartColors.current()
    val peak = max(slots.maxOfOrNull { max(it.up, it.down) } ?: 0.0, 1.0)
    // One unit for the whole axis, picked from the largest bar ("Wh" or "kWh").
    val unit = format(peak).second
    val scale = if (unit == format(1.0).second) 1.0 else 1000.0
    val tickTop = niceTicks(0.0, peak / scale, 2).last()
    val axis = listOf(-tickTop, -tickTop / 2, 0.0, tickTop / 2, tickTop)
    val digits = decimalsFor(listOf(0.0, tickTop / 2))
    var selected by remember(slots) { mutableStateOf<Int?>(null) }
    val grow = remember { Animatable(0f) }
    LaunchedEffect(slots) {
        grow.snapTo(0f)
        grow.animateTo(1f, tween(REVEAL_MILLIS, easing = FastOutSlowInEasing))
    }
    val ticks = remember(slots) { labelTicks(slots.map { it.label }) }

    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(slots.size) {
                    detectTapGestures { p -> selected = slotAt(p.x, size.width.toFloat(), gutter(measurer, axis, digits, unit, absolute = true), slots.size)?.takeUnless { it == selected } }
                }
                .pointerInput(slots.size) {
                    detectHorizontalDragGestures { change, _ ->
                        selected = slotAt(change.position.x, size.width.toFloat(), gutter(measurer, axis, digits, unit, absolute = true), slots.size)
                    }
                },
        ) {
            val plot = PlotArea(gutter(measurer, axis, digits, unit, absolute = true).toPx(), UNIT_ROOM.toPx(), size.width, size.height - X_LABEL_ROOM.toPx())
            val mid = plot.top + plot.height / 2
            fun y(v: Double) = mid - (v / tickTop * plot.height / 2).toFloat()
            drawYAxis(measurer, colors, axis, digits, unit, plot, absolute = true) { y(it) }
            drawLine(colors.axis, Offset(plot.left, mid), Offset(plot.right, mid), 1.dp.toPx())
            drawXAxis(measurer, colors, ticks, plot)
            if (slots.isEmpty()) return@Canvas
            val slotWidth = plot.width / slots.size
            val bar = (slotWidth - 2.dp.toPx()).coerceIn(1.dp.toPx(), 22.dp.toPx())
            val radius = CornerRadius(min(4.dp.toPx(), bar / 2))
            slots.forEachIndexed { i, s ->
                val x = plot.left + i * slotWidth + (slotWidth - bar) / 2
                val dim = selected != null && selected != i
                val upH = (s.up / scale / tickTop * plot.height / 2 * grow.value).toFloat()
                val downH = (s.down / scale / tickTop * plot.height / 2 * grow.value).toFloat()
                if (upH > 0.5f) drawRoundRect(upColor.copy(alpha = if (dim) 0.35f else 1f), Offset(x, mid - upH - 1.dp.toPx()), Size(bar, upH), radius)
                if (downH > 0.5f) drawRoundRect(downColor.copy(alpha = if (dim) 0.35f else 1f), Offset(x, mid + 1.dp.toPx()), Size(bar, downH), radius)
            }
            val sel = selected?.takeIf { it in slots.indices } ?: return@Canvas
            val s = slots[sel]
            val (upValue, upUnit) = format(s.up)
            val (downValue, downUnit) = format(s.down)
            drawTooltip(
                measurer, colors, s.title,
                listOf(TooltipRow(upColor, upLabel, "$upValue $upUnit"), TooltipRow(downColor, downLabel, "$downValue $downUnit")),
                plot.left + (sel + 0.5f) * slotWidth, plot,
            )
        }
        Legend(listOf(upLabel to upColor, downLabel to downColor))
    }
}

@Composable
private fun Legend(items: List<Pair<String, Color>>) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { (label, color) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.size(width = 12.dp, height = 3.dp)) { drawRoundRect(color, cornerRadius = CornerRadius(2.dp.toPx())) }
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

internal class ChartColors(val axis: Color, val grid: Color, val guide: Color, val label: Color, val text: Color, val cursor: Color, val surface: Color, val tooltip: Color) {
    companion object {
        @Composable
        fun current(): ChartColors {
            val scheme = MaterialTheme.colorScheme
            return ChartColors(
                axis = scheme.outline,
                grid = scheme.outline.copy(alpha = 0.55f),
                guide = scheme.onSurfaceVariant.copy(alpha = 0.35f),
                label = VenusText.Tertiary,
                text = scheme.onSurface,
                cursor = scheme.onSurfaceVariant.copy(alpha = 0.6f),
                surface = scheme.surface,
                tooltip = scheme.surfaceContainerHighest,
            )
        }
    }
}

private data class PlotArea(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

private data class TooltipRow(val color: Color?, val label: String?, val value: String)

private val UNIT_ROOM = 26.dp
private val X_LABEL_ROOM = 22.dp
private val AXIS_STYLE = TextStyle(fontSize = 11.sp)
private const val REVEAL_MILLIS = 700

/** Room for the widest Y label (or the unit, if wider) plus a gap. */
private fun gutter(measurer: TextMeasurer, ticks: List<Double>, digits: Int, unit: String, absolute: Boolean = false): Dp {
    val widest = (ticks.map { formatNumber(if (absolute) abs(it) else it, digits) } + unit).maxOf { measurer.measure(it, AXIS_STYLE).size.width }
    return (widest / DENSITY_GUESS).dp + 8.dp
}

/** Gutter widths are computed outside a Density scope; text is measured in px at the screen density. */
private val DENSITY_GUESS get() = android.content.res.Resources.getSystem().displayMetrics.density

private fun slotAt(x: Float, width: Float, gutter: Dp, count: Int): Int? {
    if (count == 0) return null
    val left = gutter.value * DENSITY_GUESS
    if (x < left - 8 * DENSITY_GUESS) return null
    return (((x - left) / (width - left)) * count).toInt().coerceIn(0, count - 1)
}

private fun DrawScope.drawYAxis(
    measurer: TextMeasurer, colors: ChartColors, ticks: List<Double>, digits: Int, unit: String, plot: PlotArea,
    absolute: Boolean = false, y: (Double) -> Float,
) {
    ticks.forEach { t ->
        val ty = y(t)
        drawLine(colors.grid, Offset(plot.left, ty), Offset(plot.right, ty), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f)))
        val text = measurer.measure(formatNumber(if (absolute) abs(t) else t, digits), AXIS_STYLE.copy(color = colors.label))
        drawText(text, topLeft = Offset(plot.left - 8.dp.toPx() - text.size.width, ty - text.size.height / 2))
    }
    val unitText = measurer.measure(unit, AXIS_STYLE.copy(color = colors.label))
    drawText(unitText, topLeft = Offset(plot.left - 8.dp.toPx() - unitText.size.width, 0f))
}

private fun DrawScope.drawXAxis(measurer: TextMeasurer, colors: ChartColors, ticks: List<Tick>, plot: PlotArea) {
    ticks.forEach { t ->
        val text = measurer.measure(t.label, AXIS_STYLE.copy(color = colors.label))
        val cx = plot.left + plot.width * t.at
        val x = (cx - text.size.width / 2).coerceIn(plot.left - 4.dp.toPx(), size.width - text.size.width)
        drawLine(colors.grid, Offset(cx, plot.bottom), Offset(cx, plot.bottom + 3.dp.toPx()), 1f)
        drawText(text, topLeft = Offset(x, plot.bottom + 5.dp.toPx()))
    }
}

private fun DrawScope.drawTooltip(measurer: TextMeasurer, colors: ChartColors, title: String, rows: List<TooltipRow>, cx: Float, plot: PlotArea) {
    val pad = 8.dp.toPx()
    val dot = 8.dp.toPx()
    val titleText = measurer.measure(title, TextStyle(fontSize = 11.sp, color = colors.label))
    val lines = rows.map { r ->
        val text = measurer.measure(listOfNotNull(r.label, r.value).joinToString("  "), TextStyle(fontSize = 13.sp, color = colors.text))
        r to text
    }
    val width = max(titleText.size.width.toFloat(), lines.maxOf { (r, t) -> t.size.width + if (r.color != null) dot + 6.dp.toPx() else 0f }) + pad * 2
    val height = titleText.size.height + lines.sumOf { it.second.size.height } + pad * 2 + 2.dp.toPx()
    val gap = 10.dp.toPx()
    val x = if (cx + gap + width <= plot.right) cx + gap else (cx - gap - width).coerceAtLeast(0f)
    val y = plot.top
    drawRoundRect(colors.tooltip, Offset(x, y), Size(width, height), CornerRadius(10.dp.toPx()))
    drawText(titleText, topLeft = Offset(x + pad, y + pad))
    var lineY = y + pad + titleText.size.height + 2.dp.toPx()
    lines.forEach { (r, t) ->
        var tx = x + pad
        if (r.color != null) {
            drawCircle(r.color, dot / 2, Offset(tx + dot / 2, lineY + t.size.height / 2))
            tx += dot + 6.dp.toPx()
        }
        drawText(t, topLeft = Offset(tx, lineY))
        lineY += t.size.height
    }
}

/** Runs of consecutive non-null indices. */
private fun segments(values: List<Double?>): List<List<Int>> {
    val out = mutableListOf<List<Int>>()
    var run = mutableListOf<Int>()
    values.forEachIndexed { i, v ->
        if (v == null) { if (run.isNotEmpty()) out += run; run = mutableListOf() } else run += i
    }
    if (run.isNotEmpty()) out += run
    return out
}

/** Labels under the first, a few middle and the last slot. */
private fun labelTicks(labels: List<String>): List<Tick> {
    if (labels.isEmpty()) return emptyList()
    val n = labels.size
    val picks = when {
        n <= 7 -> labels.indices.toList()
        n <= 13 -> labels.indices.filter { it % 2 == 0 }
        else -> listOf(0, n / 4, n / 2, 3 * n / 4, n - 1).distinct()
    }
    return picks.map { Tick((it + 0.5f) / n, labels[it]) }
}
