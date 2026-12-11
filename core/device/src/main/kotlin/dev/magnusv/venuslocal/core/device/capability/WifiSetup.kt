package dev.magnusv.venuslocal.core.device.capability

import dev.magnusv.venuslocal.core.device.Capability

/** Moves the battery onto a Wi-Fi network (the vendor app's "Wi-Fi" reconnect form). */
interface WifiSetup : Capability {
    /** Networks the battery's radio can use, e.g. "2.4 GHz only". Null if unrestricted. */
    val bandHint: String?

    /**
     * Sends the credentials and waits until the battery reports that network with an IP address.
     * [password] null or empty for open networks. The password is never stored or logged.
     */
    suspend fun join(ssid: String, password: String?): Result<WifiJoinResult>
}

data class WifiJoinResult(val ssid: String, val ipAddress: String?)

class WifiJoinException(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NotJoined, NoBluetooth }
}
