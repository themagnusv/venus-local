package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.magnusv.venuslocal.core.hubapi.HubClient
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.client
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The rolling windows history screens offer, each with a point count that keeps charts smooth. */
internal enum class HistoryRange(val span: Duration, val points: Int, val label: Int) {
    Day(Duration.ofDays(1), 288, R.string.range_day),
    Week(Duration.ofDays(7), 336, R.string.range_week),
    Month(Duration.ofDays(30), 360, R.string.range_month),
}

/** A time window and what the hub returned for it. */
internal data class Window<T>(val from: Instant, val to: Instant, val points: Int, val data: T)

/** Loads hub history for the selected [HistoryRange]; reloads when the hub settings change. */
internal class HistoryViewModel<T>(
    private val hub: HubConnection,
    initial: HistoryRange = HistoryRange.Day,
    private val fetch: suspend HubClient.(from: Instant, to: Instant, points: Int) -> T,
) : ViewModel() {
    private val _range = MutableStateFlow(initial)
    val range: StateFlow<HistoryRange> = _range.asStateFlow()

    private val _state = MutableStateFlow<HubState<Window<T>>>(HubState.Loading)
    val state: StateFlow<HubState<Window<T>>> = _state.asStateFlow()

    private var loading: Job? = null

    init {
        viewModelScope.launch { hub.settings.collect { load() } }
    }

    fun select(range: HistoryRange) {
        _range.value = range
        load()
    }

    fun load() {
        val client = hub.client() ?: run { _state.value = HubState.NotConfigured; return }
        val range = _range.value
        val to = Instant.now()
        val from = to.minus(range.span)
        loading?.cancel()
        loading = viewModelScope.launch {
            // Keep the old chart up while the next range loads, so switching doesn't flash.
            if (_state.value !is HubState.Ready) _state.value = HubState.Loading
            _state.value = runCatching { Window(from, to, range.points, client.fetch(from, to, range.points)) }
                .fold({ HubState.Ready(it) }, { HubState.Failed(it.message) })
        }
    }
}

@Composable
internal fun RangeChips(selected: HistoryRange, onSelect: (HistoryRange) -> Unit, ranges: List<HistoryRange> = HistoryRange.entries) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ranges.forEach { r ->
            FilterChip(r == selected, { onSelect(r) }, { Text(stringResource(r.label)) }, Modifier.testTag("range.${r.name.lowercase()}"))
        }
    }
}

/**
 * Labels on round moments inside the window: every 6 hours for a day, each midnight for a week,
 * every 7th midnight beyond.
 */
internal fun timeTicks(from: Instant, to: Instant, zone: ZoneId, locale: Locale): List<Tick> {
    val span = Duration.between(from, to)
    val format = tickFormat(span, locale)
    val start = from.atZone(zone)
    val (first, step) = when {
        span <= Duration.ofDays(1) -> start.truncatedTo(ChronoUnit.HOURS).withHour(start.hour / 6 * 6) to Duration.ofHours(6)
        span <= Duration.ofDays(7) -> start.truncatedTo(ChronoUnit.DAYS) to Duration.ofDays(1)
        else -> start.truncatedTo(ChronoUnit.DAYS) to Duration.ofDays(7)
    }
    return generateSequence(first) { it.plus(step) }
        .takeWhile { !it.toInstant().isAfter(to) }
        .filter { !it.toInstant().isBefore(from) }
        .map { Tick(Duration.between(from, it.toInstant()).toMillis().toFloat() / span.toMillis(), it.format(format)) }
        // A label hard against either edge gets clipped or collides with its neighbour.
        .filter { it.at in 0.04f..0.96f }
        .toList()
}

/** When slot [index] of [count] in the window falls, as the tooltip shows it. */
internal fun slotTime(from: Instant, to: Instant, count: Int, index: Int, zone: ZoneId, locale: Locale): String {
    val span = Duration.between(from, to)
    val t = from.plusMillis((span.toMillis() * (index + 0.5) / count).toLong()).atZone(zone)
    val pattern = if (span <= Duration.ofDays(1)) "HH:mm" else "EEE d MMM, HH:mm"
    return t.format(DateTimeFormatter.ofPattern(pattern, locale))
}

private fun tickFormat(span: Duration, locale: Locale): DateTimeFormatter = when {
    span <= Duration.ofDays(1) -> DateTimeFormatter.ofPattern("HH:mm", locale)
    span <= Duration.ofDays(7) -> DateTimeFormatter.ofPattern("EEE", locale)
    else -> DateTimeFormatter.ofPattern("d MMM", locale)
}
