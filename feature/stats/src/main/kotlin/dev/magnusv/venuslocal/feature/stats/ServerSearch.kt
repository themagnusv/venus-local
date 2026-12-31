package dev.magnusv.venuslocal.feature.stats

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.magnusv.venuslocal.core.designsystem.component.BusyIndicator
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.hubapi.FoundHub
import dev.magnusv.venuslocal.core.hubapi.HubDiscovery
import dev.magnusv.venuslocal.core.hubapi.HubSettings
import dev.magnusv.venuslocal.core.hubapi.withPairsAsOne
import kotlinx.coroutines.launch

/** Servers on this network, looked for at once, and a field for any other address. A tap connects; the password is asked only if needed. */
@Composable
internal fun ServerSearch(network: LocalNetwork, current: HubSettings?, onConnected: suspend (HubSettings) -> Unit) {
    val scope = rememberCoroutineScope()
    var run by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf(emptyList<FoundHub>()) }
    var running by remember { mutableStateOf(true) }
    var noWifi by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    /** The address being tried, or refused. */
    var chosen by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<Refusal?>(null) }

    LaunchedEffect(run) {
        found = emptyList()
        val ip = network.localIpv4()
        noWifi = ip == null
        running = ip != null
        if (ip != null) HubDiscovery().search(HubDiscovery.subnetHosts(ip, network.prefixLength() ?: 24)).collect { found = found + it }
        running = false
    }

    fun choose(address: String) {
        if (busy) return
        chosen = address
        refused = null
        busy = true
        scope.launch {
            val settings = HubSettings(address, current?.token)
            refused = tryServer(settings)
            busy = false
            if (refused == null) onConnected(settings)
        }
    }

    Row(Modifier.fillMaxWidth().padding(start = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.hub_on_network), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (running) {
            BusyIndicator()
            Spacer(Modifier.width(12.dp))
        } else {
            IconButton({ run++ }, Modifier.testTag("hub.search")) { Icon(Icons.Rounded.Refresh, stringResource(R.string.hub_search)) }
        }
    }
    val servers = found.withPairsAsOne(done = !running)
    if (servers.isNotEmpty()) {
        SectionCard {
            servers.forEach { hub ->
                SettingRow(hub.address, icon = Icons.Rounded.Dns, onClick = { choose(hub.address) }, testTag = "hub.found.${hub.address}") {
                    if (busy && chosen == hub.address) BusyIndicator()
                    else if (hub.address == current?.address) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    } else if (!running) {
        Text(
            stringResource(if (noWifi) R.string.hub_search_no_wifi else R.string.hub_search_none),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
    OutlinedTextField(
        value = typed,
        onValueChange = { typed = it.trim(); refused = null },
        label = { Text(stringResource(R.string.hub_other_address)) },
        placeholder = { Text("192.168.0.132:8080") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { if (typed.isNotBlank()) choose(typed) }),
        modifier = Modifier.fillMaxWidth().testTag("hub.address"),
    )
    val address = chosen
    if (address != null) when (val why = refused) {
        null -> Unit
        Refusal.Password -> PasswordDialog(address, onDismiss = { refused = null }, onConnected = onConnected)
        else -> Text("$address · ${why.text()}", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 8.dp))
    }
    if (typed.isNotBlank()) {
        PrimaryButton(stringResource(R.string.hub_connect), busy = busy && chosen == typed, enabled = true, testTag = "hub.save", onClick = { choose(typed) })
    }
}
