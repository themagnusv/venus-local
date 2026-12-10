package dev.magnusv.venuslocal.core.device.link

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Platform port for Bluetooth LE. Implemented on Android in `:transport:ble`. */
interface BleConnector {
    /** Throws [LinkException] when the link can't be established. */
    suspend fun connect(address: String, profile: GattProfile): BleLink

    /** Advertisements whose name starts with one of [namePrefixes]. Runs until cancelled. */
    fun scan(namePrefixes: List<String>): Flow<BleAdvertisement>
}

data class GattProfile(
    val service: String,
    val writeCharacteristic: String,
    val notifyCharacteristic: String,
    val preferredMtu: Int = 247,
)

data class BleAdvertisement(val address: String, val name: String, val rssi: Int)

interface BleLink : AutoCloseable {
    val connected: StateFlow<Boolean>

    /** Raw notification payloads, in order. */
    val incoming: Flow<ByteArray>

    suspend fun write(bytes: ByteArray, withResponse: Boolean = true)

    /** Negotiated ATT MTU; a write carries at most `mtu - 3` bytes. */
    val mtu: Int get() = DEFAULT_MTU

    /** Shorter connection interval for bulk transfers (firmware updates); costs radio power. */
    fun setFastLink(fast: Boolean) = Unit

    companion object {
        const val DEFAULT_MTU = 23
    }
}
