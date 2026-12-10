package dev.magnusv.venuslocal.feature.stats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.designsystem.theme.VenusText
import dev.magnusv.venuslocal.core.device.driver.AppLog
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.client
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Who a log line comes from; the hub's lines are mqtt/http/hub/other, the app's own are app/api. */
internal enum class LogSource(val label: Int, val color: Color) {
    Mqtt(R.string.log_mqtt, EnergyColors.Backup),
    Http(R.string.log_http, EnergyColors.Grid),
    Hub(R.string.log_hub, EnergyColors.Charging),
    App(R.string.log_app, EnergyColors.Discharging),
    ;

    companion object {
        fun of(source: String) = when (source) {
            "mqtt" -> Mqtt
            "http" -> Http
            "app", "api" -> App
            else -> Hub
        }
    }
}

internal data class LogEntry(val key: String, val ts: Instant, val source: LogSource, val text: String)

/** Merges the hub's log (read every [POLL_MILLIS]) with the app's own; keeps the newest [KEEP]. */
internal class LiveLogViewModel(private val hub: HubConnection) : ViewModel() {
    private val _lines = MutableStateFlow<List<LogEntry>>(emptyList())
    val lines: StateFlow<List<LogEntry>> = _lines.asStateFlow()

    private val _hubError = MutableStateFlow<String?>(null)
    val hubError: StateFlow<String?> = _hubError.asStateFlow()

    private var hubAfter = 0L
    private var appAfter = (AppLog.since(0).lastOrNull()?.seq ?: 0L) - APP_BACKLOG

    /** Polls while the caller's coroutine runs (the screen is started); stops with it. */
    suspend fun follow() {
        while (true) {
            fetch()
            delay(POLL_MILLIS)
        }
    }

    private suspend fun fetch() {
        val fresh = mutableListOf<LogEntry>()
        hub.client()?.let { client ->
            runCatching { client.log(hubAfter, limit = 500) }
                .onSuccess { page ->
                    // A restarted hub numbers from 1 again and answers with its newest lines.
                    page.lines.forEach { l ->
                        fresh += LogEntry("h${l.seq}-${l.ts}", runCatching { Instant.parse(l.ts) }.getOrElse { Instant.now() }, LogSource.of(l.source), l.text)
                    }
                    hubAfter = page.next
                    _hubError.value = null
                }
                .onFailure { _hubError.value = it.message }
        }
        AppLog.since(appAfter).forEach { l ->
            fresh += LogEntry("a${l.seq}", l.ts, LogSource.of(l.source), "${l.source}  ${l.text}")
            appAfter = l.seq
        }
        if (fresh.isEmpty()) return
        val keys = _lines.value.mapTo(HashSet()) { it.key }
        _lines.value = (_lines.value + fresh.filter { it.key !in keys }).sortedBy { it.ts }.takeLast(KEEP)
    }

    fun clear() {
        _lines.value = emptyList()
    }

    private companion object {
        const val POLL_MILLIS = 2_000L
        const val KEEP = 3_000
        const val APP_BACKLOG = 300L
    }
}

/** Everything the hub exchanges with the battery and every call the app makes, as it happens. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveLogScreen(hub: HubConnection, onBack: () -> Unit) {
    val vm = viewModel(key = "live-log") { LiveLogViewModel(hub) }
    val all by vm.lines.collectAsStateWithLifecycle()
    val hubError by vm.hubError.collectAsStateWithLifecycle()
    var paused by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    var shown by remember { mutableStateOf(LogSource.entries.toSet()) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.follow() } }

    val source = if (paused) frozen else all
    val visible = remember(source, shown, query) {
        source.filter { it.source in shown && (query.isBlank() || it.text.contains(query, ignoreCase = true)) }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atBottom by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 2 } ?: true } }
    // Follow new lines until the user scrolls up to read back; scrolling down to the end follows again.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) follow = false else if (atBottom) follow = true }
    LaunchedEffect(visible.size, follow) { if (follow && visible.isNotEmpty()) list.scrollToItem(visible.lastIndex) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VenusTopBar(stringResource(R.string.log_title), onBack = onBack) {
                IconButton({ searching = !searching; if (!searching) query = "" }, Modifier.testTag("log.search")) { Icon(Icons.Rounded.Search, stringResource(R.string.log_search)) }
                IconButton({ if (!paused) frozen = all; paused = !paused }, Modifier.testTag("log.pause")) {
                    Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, stringResource(if (paused) R.string.log_resume else R.string.log_pause))
                }
                IconButton(vm::clear, Modifier.testTag("log.clear")) { Icon(Icons.Rounded.DeleteSweep, stringResource(R.string.log_clear)) }
            }
        },
        floatingActionButton = {
            AnimatedVisibility(!follow && !atBottom, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                SmallFloatingActionButton({ scope.launch { list.animateScrollToItem((visible.size - 1).coerceAtLeast(0)); follow = true } }) {
                    Icon(Icons.Rounded.ArrowDownward, stringResource(R.string.log_latest))
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LogSource.entries.forEach { s ->
                    FilterChip(
                        selected = s in shown,
                        onClick = { shown = if (s in shown) shown - s else shown + s },
                        label = { Text(stringResource(s.label)) },
                        leadingIcon = { Box(Modifier.size(8.dp).background(s.color, CircleShape)) },
                        modifier = Modifier.testTag("log.${s.name.lowercase()}"),
                    )
                }
            }
            AnimatedVisibility(searching) {
                OutlinedTextField(
                    query, { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.log_search_hint)) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
            hubError?.let {
                Text(
                    stringResource(R.string.log_hub_error, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = EnergyColors.Warning,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (visible.isEmpty()) {
                Text(stringResource(R.string.log_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            }
            val clipboard = LocalClipboardManager.current
            LazyColumn(state = list, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 80.dp), modifier = Modifier.fillMaxSize()) {
                items(visible, key = { it.key }) { e ->
                    LogRow(e, onCopy = { clipboard.setText(AnnotatedString(e.text)) }, modifier = Modifier.animateItem())
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogRow(e: LogEntry, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val toBattery = stringResource(R.string.log_to_battery)
    val fromBattery = stringResource(R.string.log_from_battery)
    val (direction, body) = remember(e.text) { describe(e, toBattery, fromBattery) }
    Row(
        modifier
            .fillMaxWidth()
            .combinedClickable(onClick = { open = !open }, onLongClick = onCopy)
            .background(if (open) MaterialTheme.colorScheme.surface else Color.Transparent, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .animateContentSize(),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.padding(top = 5.dp).size(6.dp).background(e.source.color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(TIME.format(e.ts), style = MONO.copy(color = VenusText.Tertiary))
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            if (direction != null) Text(direction, style = MONO.copy(color = if (direction.startsWith("→")) EnergyColors.Grid else e.source.color))
            Text(
                if (open) e.text else body,
                style = MONO.copy(color = MaterialTheme.colorScheme.onSurface),
                maxLines = if (open) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * MQTT lines read as "→ battery cd=01" / "← battery cd=1,…" instead of the full topic, which shows
 * when the line is opened.
 */
private fun describe(e: LogEntry, toBattery: String, fromBattery: String): Pair<String?, String> {
    if (e.source != LogSource.Mqtt) return null to e.text
    val rest = e.text.removePrefix("mqtt").trimStart()
    val topic = rest.substringBefore(' ')
    val parts = topic.split('/')
    if (parts.size != 5) return null to rest
    val payload = rest.substringAfter(' ', "")
    return when (parts[2]) {
        "App" -> "→ $toBattery" to payload
        "device" -> "← $fromBattery" to payload
        else -> null to rest
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())
private val MONO = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 15.sp)
