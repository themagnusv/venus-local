package dev.magnusv.venuslocal.core.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.testingStore by preferencesDataStore("testing")

/** "Show untested controls": also offer controls on routes not yet verified on hardware. Off by default. */
class PreferencesTestingSwitch(private val context: Context, scope: CoroutineScope) {
    private val key = booleanPreferencesKey("untested")

    val enabled: StateFlow<Boolean> = context.testingStore.data
        .map { it[key] == true }
        .stateIn(scope, SharingStarted.Eagerly, false)

    suspend fun set(on: Boolean) {
        context.testingStore.edit { it[key] = on }
    }
}
