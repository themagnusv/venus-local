package dev.magnusv.venuslocal.driver.marstek.hm

import java.time.LocalDateTime

/** Payload builders for set commands. One function per command keeps the byte layouts greppable. */
internal object HmRequests {
    fun flag(on: Boolean) = byteArrayOf(if (on) 1 else 0)
    fun watts(w: Int) = le16(w)
    fun signedWatts(w: Int) = le16(w)
    fun percent(p: Int) = byteArrayOf(p.toByte())
    fun workMode(mode: Int) = byteArrayOf(mode.toByte())
    fun bluetooth(enabled: Boolean) = byteArrayOf(0x0A, if (enabled) 1 else 0)
    fun localApi(enabled: Boolean, port: Int) = byteArrayOf(if (enabled) 1 else 0) + le16(port)
    fun peakShaving(enabled: Boolean, watts: Int) = byteArrayOf(if (enabled) 1 else 0) + le16(watts)
    fun factoryReset(type: Int) = byteArrayOf(type.toByte())

    fun time(t: LocalDateTime) = le16(t.year) + byteArrayOf(
        t.monthValue.toByte(), t.dayOfMonth.toByte(), t.hour.toByte(), t.minute.toByte(), t.second.toByte(),
    )
}
