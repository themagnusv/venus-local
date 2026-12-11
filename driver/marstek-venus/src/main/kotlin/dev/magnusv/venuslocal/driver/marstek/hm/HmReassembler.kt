package dev.magnusv.venuslocal.driver.marstek.hm

/**
 * Turns a stream of BLE notifications into whole frames. Notifications may split one frame or
 * pack several; corrupt bytes are skipped one at a time so a valid frame behind them survives.
 * See docs/ble-protocol.md §2.4.
 */
internal class HmReassembler {
    private val buffer = ArrayDeque<Byte>()
    private var lastByteAt = 0L

    /** Feeds a notification; returns every complete, checksum-valid HM frame now available. */
    fun feed(chunk: ByteArray, nowMillis: Long = System.currentTimeMillis()): List<HmFrame> {
        if (buffer.isNotEmpty() && nowMillis - lastByteAt > STALE_MILLIS) buffer.clear()
        lastByteAt = nowMillis
        chunk.forEach { buffer.addLast(it) }

        val frames = mutableListOf<HmFrame>()
        while (true) {
            while (buffer.isNotEmpty() && buffer.first().u8() != HmFrame.MAGIC) buffer.removeFirst()
            if (buffer.size < 4) break

            val b1 = buffer[1].u8()
            val b2 = buffer[2].u8()
            val b3 = buffer[3].u8()
            val shape = when {
                b2 == HmFrame.MARKER && b1 >= 5 -> Shape.Normal
                b3 == HmFrame.MARKER -> Shape.Transition
                else -> Shape.Ota
            }
            val length = if (shape == Shape.Normal) b1 else (b1 shl 8) or b2
            val minLength = if (shape == Shape.Transition) 6 else 5
            if (length < minLength || length > MAX_FRAME) {
                buffer.removeFirst()
                continue
            }
            if (buffer.size < length) break

            val raw = ByteArray(length) { buffer[it] }
            if (HmFrame.checksum(raw, length - 1) != raw[length - 1]) {
                buffer.removeFirst()
                continue
            }
            repeat(length) { buffer.removeFirst() }

            frames += when (shape) {
                Shape.Normal -> HmFrame(raw[3].u8(), raw.copyOfRange(4, length - 1))
                Shape.Transition -> HmFrame(raw[4].u8(), raw.copyOfRange(5, length - 1), HmFrame.Kind.Transition)
                Shape.Ota -> HmFrame(raw[3].u8(), raw.copyOfRange(4, length - 1), HmFrame.Kind.Ota)
            }
        }
        if (buffer.size > MAX_FRAME * 2) buffer.clear()
        return frames
    }

    private enum class Shape { Normal, Transition, Ota }

    private companion object {
        const val MAX_FRAME = 4096
        const val STALE_MILLIS = 1_000L
    }
}

internal fun Byte.u8() = toInt() and 0xFF
