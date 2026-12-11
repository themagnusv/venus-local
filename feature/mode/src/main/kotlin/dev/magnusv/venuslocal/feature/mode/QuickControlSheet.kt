package dev.magnusv.venuslocal.feature.mode

import dev.magnusv.venuslocal.core.designsystem.format.wattsLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.exposeTestTags
import androidx.compose.ui.platform.testTag
import dev.magnusv.venuslocal.core.model.Power
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

internal enum class QuickAction { Charge, Discharge }

private val DURATIONS = listOf(15.minutes, 30.minutes, 1.hours, 2.hours, 4.hours)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickControlSheet(action: QuickAction, maxPower: Power, onDismiss: () -> Unit, onStart: (Power, Duration) -> Unit) {
    var watts by remember { mutableFloatStateOf(minOf(800f, maxPower.watts.toFloat())) }
    watts = watts.coerceIn(STEP.toFloat(), maxPower.watts.toFloat().coerceAtLeast(STEP.toFloat()))
    var duration by remember { mutableStateOf(1.hours) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.exposeTestTags().fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(if (action == QuickAction.Charge) R.string.quick_charge else R.string.quick_discharge),
                style = MaterialTheme.typography.titleLarge,
            )
            val rounded = (watts / STEP).roundToInt() * STEP
            Text(wattsLabel(rounded), style = MaterialTheme.typography.displayMedium)
            Slider(value = watts, onValueChange = { watts = it }, valueRange = STEP.toFloat()..maxPower.watts.toFloat().coerceAtLeast(STEP.toFloat()))
            Text(stringResource(R.string.quick_duration), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DURATIONS.forEach { d -> FilterChip(selected = d == duration, onClick = { duration = d }, label = { Text(durationLabel(d)) }, modifier = Modifier.testTag("quick.duration.${d.inWholeMinutes}")) }
            }
            PrimaryButton(stringResource(R.string.quick_start), {
                // Positive = discharge, negative = charge (PassiveControl contract).
                onStart(Power(if (action == QuickAction.Charge) -rounded else rounded), duration)
            }, testTag = "quick.start")
        }
    }
}

@Composable
private fun durationLabel(d: Duration): String =
    if (d < 1.hours) stringResource(R.string.duration_minutes, d.inWholeMinutes.toInt())
    else stringResource(R.string.duration_hours, d.inWholeHours.toInt())

private const val STEP = 50
