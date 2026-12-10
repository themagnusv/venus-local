package dev.magnusv.venuslocal.core.model

/**
 * How a device is known to the app. [id] is stable for the life of the hardware (driver-defined,
 * usually a MAC) and is what gets persisted.
 */
data class DeviceIdentity(
    val id: String,
    val driverId: String,
    val model: String,
    val name: String,
    val addresses: DeviceAddresses,
    /** Driver-private hints worth persisting (e.g. last seen firmware). Opaque to the app. */
    val properties: Map<String, String> = emptyMap(),
)

/** Set by discovery to say how a device was found: [FOUND_BY_HUB], or absent (Wi-Fi or Bluetooth, per its addresses). */
const val PROP_FOUND_BY = "foundBy"
const val FOUND_BY_HUB = "hub"

data class DeviceAddresses(
    val host: String? = null,
    val port: Int? = null,
    /** Bluetooth address, `AA:BB:CC:DD:EE:FF`. */
    val bluetooth: String? = null,
)

data class FirmwareInfo(val components: List<FirmwareComponent>)

data class FirmwareComponent(val name: String, val version: String)
