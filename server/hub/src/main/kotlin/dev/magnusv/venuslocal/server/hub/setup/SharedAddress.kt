package dev.magnusv.venuslocal.server.hub.setup

import java.net.InetSocketAddress
import java.net.Socket

/** The address two servers share: the one the battery is on holds it. */
class SharedAddress(val address: String, private val port: Int) {
    fun answers(): Boolean = runCatching { Socket().use { it.connect(InetSocketAddress(address, port), TIMEOUT_MILLIS) } }.isSuccess

    private companion object {
        const val TIMEOUT_MILLIS = 1_500
    }
}
