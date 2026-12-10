package dev.magnusv.venuslocal.feature.stats

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.designsystem.theme.VenusText
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.hubapi.EventDto
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.IncidentDto
import dev.magnusv.venuslocal.core.hubapi.client
import dev.magnusv.venuslocal.core.ui.HoldConfigLink
import dev.magnusv.venuslocal.core.ui.WithDevice
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class EventsData(val events: List<EventDto>, val incidents: List<IncidentDto>)

internal class EventsViewModel(private val hub: HubConnection, private val deviceId: String) : ViewModel() {
    private val _state = MutableStateFlow<HubState<EventsData>>(HubState.Loading)
    val state: StateFlow<HubState<EventsData>> = _state.asStateFlow()

    init {
        viewModelScope.launch { hub.settings.collect { load() } }
    }

    fun load() {
        val client = hub.client() ?: run { _state.value = HubState.NotConfigured; return }
        viewModelScope.launch {
            _state.value = runCatching {
                coroutineScope {
                    val events = async { client.events(deviceId, limit = 200) }
                    val incidents = async { runCatching { client.incidents() }.getOrDefault(emptyList()) }
                    EventsData(events.await(), incidents.await())
                }
            }.fold({ HubState.Ready(it) }, { HubState.Failed(it.message) })
        }
    }
}

/** Alerts the hub raised and the battery failures it recorded, newest first. */
@Composable
internal fun EventsScreen(directory: DeviceDirectory, hub: HubConnection, deviceId: String, onBack: () -> Unit, onOpenHubSetup: () -> Unit) =
    WithDevice(directory, deviceId) { device, _ ->
        HoldConfigLink(device)
        val vm = viewModel(key = "events-$deviceId") { EventsViewModel(hub, deviceId) }
        val state by vm.state.collectAsStateWithLifecycle()
        val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
        val format = remember(locale) { DateTimeFormatter.ofPattern("d MMM, HH:mm", locale).withZone(ZoneId.systemDefault()) }

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = { VenusTopBar(stringResource(R.string.page_events), onBack = onBack) },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                HubContent(state, onSetup = onOpenHubSetup, onRetry = vm::load) { data ->
                    if (data.events.isEmpty() && data.incidents.isEmpty()) {
                        Text(stringResource(R.string.events_none), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                        return@HubContent
                    }
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (data.incidents.isNotEmpty()) {
                            item { Heading(stringResource(R.string.events_incidents)) }
                            items(data.incidents, key = { "i-${it.id}" }) { IncidentCard(it) }
                            item { Heading(stringResource(R.string.events_alerts)) }
                        }
                        items(data.events, key = { "e-${it.id}" }) { e ->
                            EventCard(e, runCatching { format.format(Instant.parse(e.ts)) }.getOrDefault(e.ts))
                        }
                    }
                }
            }
        }
    }

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp, top = 8.dp))

@Composable
private fun EventCard(e: EventDto, time: String) {
    var open by remember { mutableStateOf(false) }
    val (icon, color) = when (e.severity) {
        "critical", "error" -> Icons.Rounded.ErrorOutline to EnergyColors.Danger
        "warning" -> Icons.Rounded.WarningAmber to EnergyColors.Warning
        else -> Icons.Rounded.Info to EnergyColors.Grid
    }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
        Row(Modifier.padding(16.dp).animateContentSize(), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(32.dp).background(color.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = color, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(e.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis)
                    Text(time, style = MaterialTheme.typography.labelSmall, color = VenusText.Tertiary)
                }
                Text(e.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun IncidentCard(incident: IncidentDto) {
    var open by remember { mutableStateOf(false) }
    val lines = incident.summary.lines().filter { it.isNotBlank() }
    val title = lines.firstOrNull()?.trimStart('#', ' ') ?: incident.id
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
        Column(Modifier.padding(16.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = EnergyColors.Danger, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                lines.drop(1).joinToString("\n").ifEmpty { incident.summary },
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = if (open) FontFamily.Monospace else FontFamily.Default),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (open) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
