package dev.magnusv.venuslocal.core.data

import android.content.Context
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.DriverRegistry
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.client
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class AppDeviceDirectory(
    context: Context,
    private val registry: DriverRegistry,
    private val environment: DriverEnvironment,
    /** Where changes go while the home server reaches a battery; null without one. */
    private val hub: HubConnection? = null,
) : DeviceDirectory {
    private val store = SavedDevicesStore(context)
    private val open = mutableMapOf<String, Opened>()

    /** A live device and its change queue, which share one lifetime. */
    private class Opened(val device: Device, val changes: DeviceChanges, private val scope: CoroutineScope) : AutoCloseable {
        override fun close() {
            scope.cancel()
            device.close()
        }
    }

    private val _changeEvents = MutableSharedFlow<DeviceChanges.Event>(extraBufferCapacity = 32)
    override val changeEvents: Flow<DeviceChanges.Event> = _changeEvents.asSharedFlow()

    override val saved: StateFlow<List<DeviceIdentity>> = store.devices.stateIn(
        environment.scope,
        SharingStarted.Eagerly,
        // Read once synchronously so the first screen already knows whether devices exist.
        runBlocking { runCatching { store.devices.first() }.getOrDefault(emptyList()) },
    )

    init {
        // Names follow the home server while one is set up: checked now and every few minutes.
        hub?.let { h ->
            environment.scope.launch {
                h.settings.collectLatest { settings ->
                    if (settings == null) return@collectLatest
                    while (true) {
                        syncNames()
                        delay(NAME_SYNC_MILLIS)
                    }
                }
            }
        }
    }

    override fun device(id: String): Device? = opened(id)?.device

    override fun changes(id: String): DeviceChanges? = opened(id)?.changes

    private fun opened(id: String): Opened? = synchronized(open) {
        open[id] ?: run {
            val identity = saved.value.firstOrNull { it.id == id } ?: return null
            val driver = registry.byId(identity.driverId) ?: return null
            val device = driver.open(identity, environment)
            val parent = environment.scope.coroutineContext
            val scope = CoroutineScope(parent + SupervisorJob(parent.job))
            val changes = DeviceChanges(device.capabilities, scope, hub?.let { HubChangeForwarder(it, device) })
            scope.launch {
                changes.events.collect { event ->
                    if (event is DeviceChanges.Event.Finished) {
                        event.result.exceptionOrNull()?.let { environment.log("${identity.name}: ${event.change} failed: $it") }
                    }
                    _changeEvents.emit(event)
                }
            }
            Opened(device, changes, scope).also { open[id] = it }
        }
    }

    override fun discover(): Flow<DeviceIdentity> = merge(*registry.drivers.map { it.discover(environment) }.toTypedArray())

    override suspend fun probe(host: String): DeviceIdentity? =
        registry.drivers.firstNotNullOfOrNull { runCatching { it.probe(host, environment) }.getOrNull() }

    override suspend fun save(identity: DeviceIdentity) {
        store.update { list -> list.filterNot { it.id == identity.id } + identity }
        // Re-open with the new addresses next time it's requested.
        synchronized(open) { open.remove(identity.id)?.close() }
    }

    override suspend fun rename(id: String, name: String) {
        // Marked unsent until the home server has it, so a sync doesn't bring the server's old name back.
        store.update { list -> list.map { if (it.id == id) it.copy(name = name, properties = it.properties + (PROP_NAME_UNSENT to "1")) else it } }
        sendName(id, name)
    }

    /**
     * The home server keeps the name too, for other phones, the web page and Home Assistant. Without one,
     * or when it doesn't record this battery, the name stays on this phone.
     */
    private suspend fun sendName(id: String, name: String) {
        val key = saved.value.firstOrNull { it.id == id }?.let(::hubKey) ?: return
        val client = hub?.client() ?: return
        runCatching { client.rename(key, name) }
            .onSuccess { store.update { list -> list.map { if (it.id == id && it.name == name) it.copy(properties = it.properties - PROP_NAME_UNSENT) else it } } }
            .onFailure { environment.log("Renaming on the home server failed: ${it.message}") }
    }

    /**
     * The names here and on the home server made the same. The server's wins (the web page and other
     * phones rename there), except a name this phone couldn't send yet, or one given while the server
     * still has its default: those go to the server.
     */
    private suspend fun syncNames() {
        val client = hub?.client() ?: return
        val remote = runCatching { client.devices() }.getOrNull()?.associateBy { it.id } ?: return
        for (identity in saved.value) {
            val row = hubKey(identity)?.let(remote::get) ?: continue
            if (row.name == identity.name) continue
            // Default names: the model, with or without the end of the id (Bluetooth finds use the model alone).
            val serverDefault = row.name == row.model || row.name == "${row.model} ${row.id.takeLast(4)}"
            val phoneDefault = identity.name == identity.model || identity.name == "${identity.model} ${identity.id.takeLast(4)}"
            if (PROP_NAME_UNSENT in identity.properties || (serverDefault && !phoneDefault)) sendName(identity.id, identity.name)
            else store.update { list -> list.map { if (it.id == identity.id) it.copy(name = row.name) else it } }
        }
    }

    /** The battery's id on the home server: its Bluetooth MAC, lower case without colons. */
    private fun hubKey(identity: DeviceIdentity): String? =
        identity.addresses.bluetooth?.replace(":", "")?.lowercase()?.takeIf { it.length == 12 }

    override suspend fun forget(id: String) {
        store.update { list -> list.filterNot { it.id == id } }
        synchronized(open) { open.remove(id)?.close() }
        environment.storage.clear(id)
    }

    private companion object {
        /** A name changed here that the home server doesn't have yet. */
        const val PROP_NAME_UNSENT = "nameUnsent"
        const val NAME_SYNC_MILLIS = 5 * 60_000L
    }
}
