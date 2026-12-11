package dev.magnusv.venuslocal.core.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dev.magnusv.venuslocal.core.designsystem.component.exposeTestTags
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.ui.R

/**
 * Picks a number with a slider plus fine +/- steps. [headline] renders the big value at the top,
 * so special settings (like usable capacity vs reserve) can present it their own way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NumberSheet(
    title: String,
    initial: Int,
    range: IntRange,
    step: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
    footnote: String? = null,
    headline: @Composable (Int) -> Unit,
) {
    var value by remember { mutableIntStateOf(initial.coerceIn(range)) }
    val steps = ((range.last - range.first) / step - 1).coerceAtLeast(0)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.exposeTestTags().fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            headline(value)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalIconButton({ value = (value - step).coerceIn(range) }, Modifier.testTag("sheet.minus")) { Icon(Icons.Rounded.Remove, null) }
                Slider(
                    value = value.toFloat(),
                    onValueChange = { value = (range.first + ((it - range.first) / step).toInt() * step).coerceIn(range) },
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                    // Discrete ticks only when there are few; dozens of dots just look noisy.
                    steps = if (steps in 1..MAX_TICKS) steps else 0,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalIconButton({ value = (value + step).coerceIn(range) }, Modifier.testTag("sheet.plus")) { Icon(Icons.Rounded.Add, null) }
            }
            if (footnote != null) {
                Text(footnote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            PrimaryButton(stringResource(R.string.save), { onSave(value) }, testTag = "sheet.save")
        }
    }
}

private const val MAX_TICKS = 12
