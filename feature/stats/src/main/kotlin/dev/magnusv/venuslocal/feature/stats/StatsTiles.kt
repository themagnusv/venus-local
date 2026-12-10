package dev.magnusv.venuslocal.feature.stats

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.component.PRESSED_SCALE
import dev.magnusv.venuslocal.core.designsystem.component.PRESS_MILLIS
import dev.magnusv.venuslocal.core.designsystem.theme.VenusText
import kotlinx.coroutines.delay

/**
 * A menu tile that previews its screen: title, the headline number with its unit set smaller, a line
 * of context and, for the main tile, a chart. Gives a little under the finger.
 */
@Composable
internal fun PreviewTile(
    title: String,
    value: String?,
    unit: String?,
    detail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    /** Position in the menu; tiles come in one after another. */
    order: Int = 0,
    chart: (@Composable () -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) PRESSED_SCALE else 1f, tween(PRESS_MILLIS), label = "press")
    val enter = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(order * STAGGER_MILLIS)
        enter.animateTo(1f, tween(ENTER_MILLIS))
    }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale; scaleY = scale
                alpha = enter.value
                translationY = (1f - enter.value) * 8.dp.toPx()
            }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(interaction, indication = androidx.compose.material3.ripple(), onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (value != null) {
                Text(
                    buildAnnotatedString {
                        append(value)
                        if (unit != null) withStyle(SpanStyle(fontSize = MaterialTheme.typography.headlineSmall.fontSize * 0.6f, color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(" $unit") }
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                )
            } else {
                Text("—", style = MaterialTheme.typography.headlineSmall, color = VenusText.Tertiary)
            }
            Text(detail ?: " ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (chart != null) Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(96.dp)) { chart() }
        }
    }
}

private const val STAGGER_MILLIS = 45L
private const val ENTER_MILLIS = 240
