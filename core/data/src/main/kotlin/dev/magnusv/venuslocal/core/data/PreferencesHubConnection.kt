package dev.magnusv.venuslocal.core.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.hubStore by preferencesDataStore("hub")

/** Home hub address and token, app-wide. */
class PreferencesHubConnection(private val context: Context, scope: CoroutineScope) : HubConnection {
    private val address = stringPreferencesKey("address")
    private val token = stringPreferencesKey("token")

    override val settings: StateFlow<HubSettings?> = context.hubStore.data
        .map { prefs -> prefs[address]?.let { HubSettings(it, prefs[token]) } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override suspend fun save(settings: HubSettings?) {
        context.hubStore.edit { prefs ->
            if (settings == null) {
                prefs.remove(address)
                prefs.remove(token)
            } else {
                prefs[address] = settings.address
                val secret = settings.token
                if (secret.isNullOrBlank()) prefs.remove(token) else prefs[token] = secret
            }
        }
    }
}
