package dev.magnusv.venuslocal.feature.stats

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import java.time.Duration
import java.time.Instant
import kotlin.math.PI
import kotlin.math.sin

/** One server and whether it answers. */
@Composable
internal fun SingleServer(answer: Answer?, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ServerStack(
            when (answer) {
                null -> Lights.Off
                Answer.No -> Lights.Down
                Answer.Yes, Answer.WrongPassword -> Lights.On
            },
        )
        Text(
            when (answer) {
                null -> "…"
                Answer.Yes -> stringResource(R.string.hub_state_online)
                Answer.No -> stringResource(R.string.hub_pair_no_answer)
                Answer.WrongPassword -> stringResource(R.string.hub_state_password)
            },
            style = MaterialTheme.typography.titleMedium,
            color = if (answer == Answer.No) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * The two servers, the address they share and the battery. Both run all the time; the lit line leads to
 * the one the battery is on.
 */
@Composable
internal fun ServerPairDiagram(pair: ServerPair, modifier: Modifier = Modifier) {
    val quiet = MaterialTheme.colorScheme.outline
    val lit = EnergyColors.Idle
    val left by animateColorAsState(if (pair.left.hasBattery) lit else quiet, tween(LIGHT_MILLIS), label = "left")
    val right by animateColorAsState(if (pair.right.hasBattery) lit else quiet, tween(LIGHT_MILLIS), label = "right")
    val placed = pair.left.hasBattery || pair.right.hasBattery
    val phase by rememberInfiniteTransition(label = "sync").animateFloat(
        0f, 1f, infiniteRepeatable(tween(SYNC_MILLIS, easing = LinearEasing), RepeatMode.Restart), label = "phase",
    )
    val shared = pair.shared
    val height = LABEL + STACK_HEIGHT + if (shared != null) 40.dp + SHARED_HEIGHT + 28.dp + BATTERY_HEIGHT else 108.dp

    BoxWithConstraints(modifier.fillMaxWidth().height(height).testTag("hub.pair")) {
        val side = maxWidth * 0.22f
        val serverY = LABEL + STACK_HEIGHT / 2
        // Where the servers' lines meet: the shared address, or the battery itself.
        val meetY = if (shared != null) LABEL + STACK_HEIGHT + 40.dp + SHARED_HEIGHT / 2 else height - BATTERY_HEIGHT / 2
        val meetHalf = if (shared != null) SHARED_WIDTH / 2 else BATTERY_WIDTH / 2
        Canvas(Modifier.fillMaxSize()) {
            val gap = 8.dp.toPx()
            val a = Offset(side.toPx(), serverY.toPx())
            val b = Offset(size.width - side.toPx(), serverY.toPx())
            val meet = Offset(size.width / 2, meetY.toPx())
            val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round)
            if (pair.link != ServerPair.Link.None) {
                val from = a.x + STACK_WIDTH.toPx() / 2 + gap
                val to = b.x - STACK_WIDTH.toPx() / 2 - gap
                drawLine(quiet, Offset(from, a.y), Offset(to, a.y), stroke.width, StrokeCap.Round)
                // What each server fetches from the other, both ways.
                for (start in listOf(0f, 0.5f)) {
                    val t = (phase + start) % 1f
                    val fade = sin(PI * t).toFloat()
                    drawCircle(EnergyColors.Charging.copy(alpha = fade), 3.dp.toPx(), Offset(from + (to - from) * if (start == 0f) t else 1f - t, a.y))
                }
            }
            for ((server, color, towards) in listOf(Triple(a, left, -1), Triple(b, right, 1))) {
                val path = Path().apply {
                    moveTo(server.x, server.y + STACK_HEIGHT.toPx() / 2 + gap)
                    quadraticTo(server.x, meet.y, meet.x + towards * (meetHalf.toPx() + gap / 2), meet.y)
                }
                drawPath(path, color, style = stroke)
            }
            if (shared != null) {
                val top = meet.y + SHARED_HEIGHT.toPx() / 2 + gap / 2
                drawLine(if (placed) lit else quiet, Offset(meet.x, top), Offset(meet.x, size.height - BATTERY_HEIGHT.toPx() - gap / 2), stroke.width, StrokeCap.Round)
            }
        }
        ServerNode(pair.left, Modifier.offset(side - LABEL_WIDTH / 2))
        ServerNode(pair.right, Modifier.offset(maxWidth - side - LABEL_WIDTH / 2))
        Text(
            stringResource(
                when (pair.link) {
                    ServerPair.Link.InSync -> R.string.hub_pair_in_sync
                    ServerPair.Link.CatchingUp -> R.string.hub_pair_catching_up
                    ServerPair.Link.None -> R.string.hub_pair_not_in_sync
                },
            ),
            style = MaterialTheme.typography.labelMedium,
            color = if (pair.link == ServerPair.Link.None) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.align(Alignment.TopCenter).offset(y = serverY + 8.dp),
        )
        if (shared != null) {
            Surface(
                shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = meetY - SHARED_HEIGHT / 2).size(SHARED_WIDTH, SHARED_HEIGHT),
            ) {
                Box(contentAlignment = Alignment.Center) { Text(shared, style = MaterialTheme.typography.titleSmall, maxLines = 1) }
            }
        }
        Battery(connected = placed, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun ServerNode(node: ServerPair.Node, modifier: Modifier) {
    Column(modifier.width(LABEL_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.height(LABEL), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(node.host, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (node.answers) stringResource(R.string.hub_state_online)
                else listOfNotNull(stringResource(R.string.hub_pair_no_answer), node.lastContact?.let { silence(it) }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = if (node.answers) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                maxLines = 1,
            )
        }
        val here = stringResource(R.string.hub_pair_battery_here)
        ServerStack(if (node.answers) Lights.On else Lights.Down, if (node.hasBattery) Modifier.semantics { contentDescription = here } else Modifier)
    }
}

/** What a stack's lights show: running, not answering, not known yet. */
private enum class Lights { On, Down, Off }

/** Three rack units, each with a power light and one that blinks while the server runs. */
@Composable
private fun ServerStack(lights: Lights, modifier: Modifier = Modifier) {
    val case = MaterialTheme.colorScheme.surfaceVariant
    val dark = MaterialTheme.colorScheme.outline
    val red = MaterialTheme.colorScheme.error
    val beat by rememberInfiniteTransition(label = "lights").animateFloat(
        0f, BLINKS[0].length.toFloat(), infiniteRepeatable(tween(BLINKS[0].length * 160, easing = LinearEasing), RepeatMode.Restart), label = "beat",
    )
    Canvas(modifier.size(STACK_WIDTH, STACK_HEIGHT)) {
        val unit = Size(size.width, 20.dp.toPx())
        repeat(3) { i ->
            val top = i * (unit.height + 6.dp.toPx())
            val middle = top + unit.height / 2
            drawRoundRect(case, Offset(0f, top), unit, CornerRadius(6.dp.toPx()))
            val power = when (lights) {
                Lights.On -> EnergyColors.Charging
                Lights.Down -> if (i == 0) red else dark
                Lights.Off -> dark
            }
            val busy = lights == Lights.On && BLINKS[i][beat.toInt() % BLINKS[i].length] == '1'
            drawCircle(power, 3.dp.toPx(), Offset(12.dp.toPx(), middle))
            drawCircle(if (busy) EnergyColors.Charging else dark, 3.dp.toPx(), Offset(22.dp.toPx(), middle))
            repeat(3) { v ->
                val x = size.width - (12 + v * 6).dp.toPx()
                drawLine(dark, Offset(x, middle - 4.dp.toPx()), Offset(x, middle + 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

/** The blinking light of each unit, step by step: uneven, like a disk or network light. */
private val BLINKS = listOf("1101000110100100", "0010110001011010", "1000101101000011")

@Composable
private fun Battery(connected: Boolean, modifier: Modifier = Modifier) {
    val bolt by animateColorAsState(if (connected) EnergyColors.Idle else MaterialTheme.colorScheme.outline, tween(LIGHT_MILLIS), label = "bolt")
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = modifier.size(BATTERY_WIDTH, BATTERY_HEIGHT)) {
        Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Bolt, null, tint = bolt, modifier = Modifier.size(28.dp)) }
    }
}

/** "5 min", "3 h"; nothing within the first minute. */
@Composable
private fun silence(since: Instant): String? {
    val age = Duration.between(since, Instant.now())
    val measure = when {
        age.toMinutes() < 1 -> return null
        age.toHours() < 1 -> Measure(age.toMinutes(), MeasureUnit.MINUTE)
        age.toDays() < 1 -> Measure(age.toHours(), MeasureUnit.HOUR)
        else -> Measure(age.toDays(), MeasureUnit.DAY)
    }
    return MeasureFormat.getInstance(LocalConfiguration.current.locales[0], MeasureFormat.FormatWidth.SHORT).format(measure)
}

private val STACK_WIDTH: Dp = 72.dp
private val STACK_HEIGHT: Dp = 72.dp
private val BATTERY_WIDTH: Dp = 48.dp
private val BATTERY_HEIGHT: Dp = 68.dp
private val LABEL: Dp = 48.dp
private val LABEL_WIDTH: Dp = 144.dp
private val SHARED_WIDTH: Dp = 132.dp
private val SHARED_HEIGHT: Dp = 32.dp
private const val SYNC_MILLIS = 2_400
private const val LIGHT_MILLIS = 300
