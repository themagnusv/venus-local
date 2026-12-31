package dev.magnusv.venuslocal.feature.stats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.magnusv.venuslocal.core.designsystem.component.PrimaryButton
import dev.magnusv.venuslocal.core.designsystem.component.SectionCard
import dev.magnusv.venuslocal.core.designsystem.component.SettingRow
import dev.magnusv.venuslocal.core.designsystem.component.VenusTopBar
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.hubapi.HubClient
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubException
import dev.magnusv.venuslocal.core.hubapi.HubSettings
import kotlinx.coroutines.launch

/** The home server: how it is, its address and password. Without one, or to change it, the search. */
@Composable
internal fun HubSetupScreen(hub: HubConnection, network: LocalNetwork, onBack: () -> Unit) {
    val current by hub.settings.collectAsStateWithLifecycle()
    var searching by rememberSaveable { mutableStateOf(false) }
    val connected = current
    BackHandler(enabled = searching && connected != null) { searching = false }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            VenusTopBar(stringResource(R.string.hub_title), onBack = { if (searching && connected != null) searching = false else onBack() })
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (connected == null || searching) {
                ServerSearch(
                    network, connected,
                    onConnected = { settings ->
                        // The first server: back to where it was missed. A changed one: its page.
                        val first = connected == null
                        hub.save(settings)
                        if (first) onBack() else searching = false
                    },
                )
            } else {
                ConnectedServer(hub, connected, onChange = { searching = true })
            }
        }
    }
}

@Composable
private fun ConnectedServer(hub: HubConnection, settings: HubSettings, onChange: () -> Unit) {
    val server by rememberServerState(settings)
    val scope = rememberCoroutineScope()
    var asking by remember(settings) { mutableStateOf(true) }

    val pair = server?.pair
    if (pair != null) ServerPairDiagram(pair, Modifier.padding(vertical = 8.dp))
    else SingleServer(server?.answer, Modifier.padding(vertical = 16.dp))

    SectionCard {
        SettingRow(stringResource(if (pair?.shared != null) R.string.hub_shared_address else R.string.hub_address), description = settings.address.substringAfter("://"), testTag = "hub.server") {
            TextButton(onChange, Modifier.testTag("hub.change")) { Text(stringResource(R.string.hub_change)) }
        }
    }
    // Asked by itself once the server refuses: without a password, or after it was changed there.
    if (server?.answer == Answer.WrongPassword) {
        if (asking) PasswordDialog(settings.address, onDismiss = { asking = false }, onConnected = { hub.save(it) })
        else PrimaryButton(stringResource(R.string.hub_enter_password), busy = false, enabled = true, testTag = "hub.password", onClick = { asking = true })
    }
    TextButton({ scope.launch { hub.save(null) } }, Modifier.fillMaxWidth().testTag("hub.remove")) {
        Text(stringResource(R.string.hub_remove), color = MaterialTheme.colorScheme.error)
    }
}

/** Why a server can't be used; [Other] says it in the server's words. */
internal sealed interface Refusal {
    data object Password : Refusal
    data object NoAnswer : Refusal
    data class Other(val message: String) : Refusal

    @Composable
    fun text(): String = when (this) {
        Password -> stringResource(R.string.hub_state_wrong_password)
        NoAnswer -> stringResource(R.string.hub_pair_no_answer)
        is Other -> message
    }
}

/** Null when [settings] work. Checked before saving, so a typo can't be stored. */
internal suspend fun tryServer(settings: HubSettings): Refusal? = try {
    HubClient(settings.address, settings.token).devices()
    null
} catch (e: HubException) {
    when (e.status) {
        null -> Refusal.NoAnswer
        401, 403 -> Refusal.Password
        else -> Refusal.Other(e.message.orEmpty())
    }
} catch (e: kotlinx.serialization.SerializationException) {
    // Something answers there, but not a Venus Local server.
    Refusal.NoAnswer
}
