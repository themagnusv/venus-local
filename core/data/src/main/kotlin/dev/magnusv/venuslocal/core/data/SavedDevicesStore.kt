package dev.magnusv.venuslocal.core.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.store by preferencesDataStore("devices")

/** Persists saved device identities as JSON. The schema is private to this class. */
internal class SavedDevicesStore(private val context: Context) {
    private val key = stringPreferencesKey("saved")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Stored.serializer())

    val devices: Flow<List<DeviceIdentity>> = context.store.data.map { prefs ->
        prefs[key]?.let { raw -> runCatching { json.decodeFromString(serializer, raw) }.getOrNull() }
            .orEmpty()
            .map(Stored::toIdentity)
    }

    suspend fun update(transform: (List<DeviceIdentity>) -> List<DeviceIdentity>) {
        context.store.edit { prefs ->
            val current = prefs[key]?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()
            prefs[key] = json.encodeToString(serializer, transform(current.map(Stored::toIdentity)).map(Stored::of))
        }
    }

    @Serializable
    private data class Stored(
        val id: String,
        val driverId: String,
        val model: String,
        val name: String,
        val host: String? = null,
        val port: Int? = null,
        val bluetooth: String? = null,
        val properties: Map<String, String> = emptyMap(),
    ) {
        fun toIdentity() = DeviceIdentity(id, driverId, model, name, DeviceAddresses(host, port, bluetooth), properties)

        companion object {
            fun of(i: DeviceIdentity) = Stored(
                i.id, i.driverId, i.model, i.name, i.addresses.host, i.addresses.port, i.addresses.bluetooth, i.properties,
            )
        }
    }
}
