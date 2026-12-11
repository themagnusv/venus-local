package dev.magnusv.venuslocal.core.device.driver

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.flow.Flow

/**
 * Support for one family of batteries. To add hardware, implement this in a new `:driver:*`
 * module and register it in the app's driver list; nothing else changes.
 */
interface DeviceDriver {
    /** Stable, persisted. Never rename once shipped. */
    val id: String

    /** Human readable family name for the "add device" screen, e.g. "Marstek Venus". */
    val displayName: String

    /** Finds devices of this family. Emits as they're found; completes when the search is done. */
    fun discover(environment: DriverEnvironment): Flow<DeviceIdentity>

    /** Probes a manually entered address. Null when nothing of this family answers there. */
    suspend fun probe(host: String, environment: DriverEnvironment): DeviceIdentity?

    fun open(identity: DeviceIdentity, environment: DriverEnvironment): Device

    /** A battery the home hub records, as this driver's device; null when it isn't one of this family's. */
    fun identityOf(device: HubDevice): DeviceIdentity? = null
}
