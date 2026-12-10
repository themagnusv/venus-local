package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.capability.WifiJoinException
import dev.magnusv.venuslocal.core.device.capability.WifiJoinResult
import dev.magnusv.venuslocal.core.device.capability.WifiSetup
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.hm.WifiCredentials
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Wi-Fi provisioning over Bluetooth, mirroring the vendor app's sequence: send credentials, then
 * poll the current network until the battery reports the new one with an address. A failed join
 * leaves the battery on its previous network, so the network name alone isn't proof of success
 * when re-joining the same network; an IP must be reported after the switch.
 */
internal class VenusWifiSetup(
    private val ctx: VenusContext,
    private val onJoined: (WifiJoinResult) -> Unit = {},
) : WifiSetup {
    override val bandHint = "2.4 GHz"

    override suspend fun join(ssid: String, password: String?): Result<WifiJoinResult> = runCatching {
        val sessions = ctx.bluetooth ?: throw WifiJoinException(WifiJoinException.Reason.NoBluetooth)
        val payload = WifiCredentials.encode(ssid, password)
        sessions.withSession { session ->
            // Once only: re-sending makes the battery restart its join. Its acknowledgement can take >3 s.
            session.request(HmCommand.SET_WIFI, payload, timeoutMillis = ACK_TIMEOUT_MILLIS, attempts = 1, sensitive = true)
            delay(SETTLE_MILLIS)
            withTimeoutOrNull(JOIN_TIMEOUT_MILLIS) {
                while (true) {
                    val current = runCatching { WifiCredentials.decodeSsid(session.request(HmCommand.WIFI_INFO, byteArrayOf(0x01), attempts = 1)) }.getOrNull()
                    if (current == ssid) {
                        val ip = runCatching {
                            WifiCredentials.decodeNetwork(session.request(HmCommand.NETWORK_INFO, byteArrayOf(0x00), attempts = 1))["ip"]
                        }.getOrNull()?.takeIf { it.isNotBlank() && it != "0.0.0.0" }
                        if (ip != null) return@withTimeoutOrNull WifiJoinResult(ssid, ip)
                    }
                    delay(POLL_MILLIS)
                }
                @Suppress("UNREACHABLE_CODE") null
            } ?: throw WifiJoinException(WifiJoinException.Reason.NotJoined)
        }.also(onJoined)
    }

    private companion object {
        const val ACK_TIMEOUT_MILLIS = 12_000L
        const val SETTLE_MILLIS = 6_000L
        const val POLL_MILLIS = 4_000L
        const val JOIN_TIMEOUT_MILLIS = 60_000L
    }
}
