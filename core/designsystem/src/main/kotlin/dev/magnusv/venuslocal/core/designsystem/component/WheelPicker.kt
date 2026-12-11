package dev.magnusv.venuslocal.core.designsystem.component

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.filter

/**
 * A scrolling wheel of [count] values that wraps around (…22, 23, 00, 01…) and snaps to the
 * centre row, like the platform time wheels in the vendor app. Reports the centred value once
 * scrolling settles.
 */
@Composable
fun WheelPicker(
    count: Int,
    selected: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 56.dp,
    itemHeight: Dp = 44.dp,
    label: (Int) -> String = { "%02d".format(it) },
) {
    // A long virtual list makes the wheel feel endless; start in the middle, aligned to [selected].
    val virtual = count * LAPS
    val start = remember(count) { (LAPS / 2) * count + selected }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val centred by remember { derivedStateOf { state.firstVisibleItemIndex % count } }
    val report by rememberUpdatedState(onSelected)

    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress }.filter { !it }.collect { report(state.firstVisibleItemIndex % count) }
    }
    // Follow external changes (e.g. a draft reset) without fighting the user's scroll.
    LaunchedEffect(selected) {
        if (!state.isScrollInProgress && centred != selected) {
            state.scrollToItem(state.firstVisibleItemIndex - centred + selected)
        }
    }

    LazyColumn(
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state),
        contentPadding = PaddingValues(vertical = itemHeight),
        modifier = modifier.width(width).height(itemHeight * VISIBLE_ROWS),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        items(virtual) { index ->
            val value = index % count
            val isCentred = index == state.firstVisibleItemIndex
            Box(Modifier.fillMaxWidth().height(itemHeight), contentAlignment = Alignment.Center) {
                Text(
                    label(value),
                    style = if (isCentred) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                    color = if (isCentred) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alpha(if (isCentred) 1f else 0.55f),
                )
            }
        }
    }
}

private const val LAPS = 200
private const val VISIBLE_ROWS = 3
