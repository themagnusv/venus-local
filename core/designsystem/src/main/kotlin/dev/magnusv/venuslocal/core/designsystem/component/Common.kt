package dev.magnusv.venuslocal.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.ripple
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.format.Quantity
import dev.magnusv.venuslocal.core.designsystem.format.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VenusTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    CenterAlignedTopAppBar(
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, testTag: String? = null) {
    Button(
        onClick = onClick,
        enabled = enabled && !busy,
        modifier = modifier.then(if (testTag != null) Modifier.testTag(testTag) else Modifier).fillMaxWidth().height(56.dp),
        shape = MaterialTheme.shapes.small,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        if (busy) BusyIndicator(color = MaterialTheme.colorScheme.onPrimary) else Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BusyIndicator(color: Color = MaterialTheme.colorScheme.primary) =
    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = color)

/** "2.43 kWh" with the unit set smaller, like a dashboard readout. */
@Composable
fun QuantityText(quantity: Quantity, valueStyle: TextStyle, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    val unit = quantity.unit.text()
    Text(
        buildAnnotatedString {
            append(quantity.value)
            withStyle(SpanStyle(fontSize = valueStyle.fontSize * 0.5f)) { append(" $unit") }
        },
        style = valueStyle,
        color = color,
        modifier = modifier,
    )
}

/**
 * Small tile for a single number, e.g. "Discharged today". With [onClick] it opens the details
 * behind the number and gives a little under the finger; a new value rolls in.
 */
@Composable
fun StatTile(label: String, quantity: Quantity?, modifier: Modifier = Modifier, accent: Color? = null, onClick: (() -> Unit)? = null, testTag: String? = null) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) PRESSED_SCALE else 1f, tween(PRESS_MILLIS), label = "press")
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .then(if (onClick != null) Modifier.clickable(interaction, ripple(), onClick = onClick) else Modifier),
    ) {
        // Fills the height its row gives it, value at the bottom, so tiles side by side line up
        // even when one label wraps.
        Column(Modifier.fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Top) {
                if (accent != null) {
                    Canvas(Modifier.padding(top = 6.dp).size(8.dp)) { drawCircle(accent) }
                    Spacer(Modifier.width(8.dp))
                }
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 2)
                if (onClick != null) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
                }
            }
            AnimatedContent(
                quantity,
                transitionSpec = { (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut()) },
                label = "value",
            ) { q ->
                if (q != null) QuantityText(q, MaterialTheme.typography.headlineSmall)
                else Text("—", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Calm full-width message, used for empty and error states. */
@Composable
fun MessagePanel(title: String, body: String? = null, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        action?.invoke()
    }
}


/** A pressed card gives a little under the finger, quickly and without bounce. */
const val PRESSED_SCALE = 0.98f
const val PRESS_MILLIS = 100
