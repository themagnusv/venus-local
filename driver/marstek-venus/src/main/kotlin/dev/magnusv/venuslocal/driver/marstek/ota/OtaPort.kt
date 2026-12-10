package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.driver.marstek.hm.HmFrame
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** The link as a firmware transfer sees it, while it has the link to itself. */
internal interface OtaPort {
    /** Every incoming frame, of every [HmFrame.Kind]. */
    val frames: SharedFlow<HmFrame>
    val mtu: Int
    val connected: StateFlow<Boolean>

    /** Writes one raw frame without acknowledgement. */
    suspend fun write(frame: ByteArray)

    fun log(message: String)
}
