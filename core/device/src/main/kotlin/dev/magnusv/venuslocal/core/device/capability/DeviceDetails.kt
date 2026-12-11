package dev.magnusv.venuslocal.core.device.capability

import dev.magnusv.venuslocal.core.device.Capability
import dev.magnusv.venuslocal.core.model.FirmwareInfo
import kotlinx.coroutines.flow.StateFlow

/** Firmware versions, serial numbers and network details for the "About this battery" screen. */
interface DeviceDetails : Capability {
    val firmware: StateFlow<FirmwareInfo?>
    val properties: StateFlow<Map<DetailKey, String>>

    suspend fun reload(): Result<Unit>
}

enum class DetailKey { Model, SerialNumber, WifiNetwork, WifiSignal, IpAddress, BluetoothAddress, WifiMac }
