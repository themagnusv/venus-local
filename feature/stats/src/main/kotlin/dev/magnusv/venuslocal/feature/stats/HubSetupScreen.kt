package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.designsystem.theme.EnergyColors
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.hubapi.FoundHub
import dev.magnusv.venuslocal.core.hubapi.HubClient
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubDiscovery
import dev.magnusv.venuslocal.core.hubapi.HubSettings
import kotlinx.coroutines.launch

/** Where the home hub runs. Saving tests the connection first, so a typo can't be stored. */
@Composable
internal fun HubSetupScreen(hub: HubConnection, network: LocalNetwork, onBack: () -> Unit) {
    val current by hub.settings.collectAsStateWithLifecycle()
    var address by remember(current) { mutableStateOf(current?.address.orEmpty()) }
    var token by remember(current) { mutableStateOf(current?.token.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val scope = rememberCoroutineScope()
    val connectedText = stringResource(R.string.hub_connected)
    var search by remember { mutableStateOf<HubSearch?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { VenusTopBar(stringResource(R.string.hub_title), onBack = onBack) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.hub_intro), style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = address,
                onValueChange = { address = it.trim(); result = null },
                label = { Text(stringResource(R.string.hub_address)) },
                placeholder = { Text("192.168.0.132:8080") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().testTag("hub.address"),
            )
            HubSearchSection(
                search = search,
                selected = address,
                onSearch = {
                    scope.launch {
                        val ip = network.localIpv4()
                        if (ip == null) {
                            search = HubSearch(found = emptyList(), running = false, noWifi = true)
                            return@launch
                        }
                        search = HubSearch(found = emptyList(), running = true)
                        HubDiscovery().search(HubDiscovery.subnetHosts(ip, network.prefixLength() ?: 24)).collect { hub ->
                            val found = search!!.found + hub
                            search = search!!.copy(found = found)
                            // The common case is one server: take it right away.
                            if (address.isBlank()) address = hub.address
                        }
                        search = search!!.copy(running = false)
                    }
                },
                onPick = { address = it.address; result = null },
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it.trim(); result = null },
                label = { Text(stringResource(R.string.hub_token)) },
                supportingText = { Text(stringResource(R.string.hub_token_hint)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().testTag("hub.token"),
            )
            result?.let { (ok, text) ->
                Text(text, color = if (ok) EnergyColors.Charging else MaterialTheme.colorScheme.error)
            }
            PrimaryButton(
                stringResource(R.string.hub_save), busy = busy, enabled = address.isNotBlank(), testTag = "hub.save",
                onClick = {
                    busy = true
                    scope.launch {
                        val settings = HubSettings(address, token.ifBlank { null })
                        result = runCatching { HubClient(settings.address, settings.token).devices() }.fold(
                            onSuccess = { devices ->
                                hub.save(settings)
                                true to connectedText.format(devices.size)
                            },
                            onFailure = { false to (it.message ?: it.toString()) },
                        )
                        busy = false
                        // Let the confirmation show for a moment, then go back to where the user came from.
                        if (result?.first == true) {
                            kotlinx.coroutines.delay(900)
                            onBack()
                        }
                    }
                },
            )
            if (current != null) {
                TextButton({ scope.launch { hub.save(null); result = null } }, Modifier.fillMaxWidth().testTag("hub.remove")) {
                    Text(stringResource(R.string.hub_remove), color = MaterialTheme.colorScheme.error)
                }
            }
            Text(stringResource(R.string.hub_where), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One run of "search this network": what answered so far, and whether it's still looking. */
private data class HubSearch(val found: List<FoundHub>, val running: Boolean, val noWifi: Boolean = false)

@Composable
private fun HubSearchSection(search: HubSearch?, selected: String, onSearch: () -> Unit, onPick: (FoundHub) -> Unit) {
    TextButton(onSearch, enabled = search?.running != true, modifier = Modifier.testTag("hub.search")) {
        Icon(Icons.Rounded.Search, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.hub_search))
    }
    when {
        search == null -> Unit
        search.noWifi -> Text(stringResource(R.string.hub_search_no_wifi), color = MaterialTheme.colorScheme.error)
        search.found.isEmpty() && search.running -> Row(verticalAlignment = Alignment.CenterVertically) {
            BusyIndicator()
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.hub_searching), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        search.found.isEmpty() -> Text(stringResource(R.string.hub_search_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> SectionCard(title = stringResource(R.string.hub_found)) {
            search.found.forEach { hub ->
                SettingRow(
                    title = hub.address,
                    description = hub.zone,
                    onClick = { onPick(hub) },
                    enabled = true,
                    testTag = "hub.found.${hub.address}",
                ) {
                    RadioButton(selected = hub.address == selected, onClick = { onPick(hub) })
                }
            }
        }
    }
}

