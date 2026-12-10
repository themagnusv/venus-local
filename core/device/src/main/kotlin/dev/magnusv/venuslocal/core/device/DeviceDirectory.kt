package dev.magnusv.venuslocal.core.device

import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** The user's batteries: what's saved, finding new ones, and opening them. Screens depend on this. */
interface DeviceDirectory {
    val saved: StateFlow<List<DeviceIdentity>>

    /** The live device for a saved id, opened on first use. Null if the id isn't saved. */
    fun device(id: String): Device?

    /** Changes requested for a saved device; they run in the background for as long as [device] is open. */
    fun changes(id: String): DeviceChanges?

    /** Every change starting and finishing on any open device, for app-wide progress messages. */
    val changeEvents: Flow<DeviceChanges.Event>

    /** Searches all drivers; completes when every search is done. */
    fun discover(): Flow<DeviceIdentity>

    /** Checks a manually entered address against every driver. */
    suspend fun probe(host: String): DeviceIdentity?

    suspend fun save(identity: DeviceIdentity)

    suspend fun rename(id: String, name: String)

    suspend fun forget(id: String)
}
