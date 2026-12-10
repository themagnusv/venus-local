package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.driver.marstek.hm.HmFrame

/**
 * Frames of the firmware-update exchange (docs/ble-protocol.md §5.2). Host-to-device payloads start
 * with the direction byte 0x10; the battery's replies start with 0x00. Numbers are little-endian,
 * the 2-byte frame length big-endian.
 */
internal object OtaFrames {
    const val ACTIVATE = 0x54
    const val ACTIVATE_ACK = 0x00
    const val TRANSITION_ACTIVATE = 0x10
    const val DISCOVER = 0x3A
    const val SIZE = 0x50
    const val CHUNK = 0x51
    const val FINISH = 0x52

    const val CHUNK_SIZE = 128
    private const val TO_DEVICE: Byte = 0x10

    /** Largest frame of the exchange (a data chunk); needs an MTU of at least this + 3. */
    const val LARGEST_FRAME = 4 + 1 + 4 + CHUNK_SIZE + 1
    const val MIN_MTU = LARGEST_FRAME + 3

    fun activate() = ota(ACTIVATE, byteArrayOf(TO_DEVICE))

    fun transitionActivate() = transition(TRANSITION_ACTIVATE, byteArrayOf(0xAA.toByte()))

    fun discover(typeFlag: Int) =
        ota(DISCOVER, byteArrayOf(TO_DEVICE, 0xD7.toByte(), 0x00, typeFlag.toByte(), 0xAA.toByte(), 0xBB.toByte()))

    fun size(size: Int, checksum: Long) = ota(SIZE, byteArrayOf(TO_DEVICE) + le32(size.toLong()) + le32(checksum))

    /** [data] is zero-padded to [CHUNK_SIZE]. */
    fun chunk(offset: Int, data: ByteArray): ByteArray {
        require(data.size <= CHUNK_SIZE)
        return ota(CHUNK, byteArrayOf(TO_DEVICE) + le32(offset.toLong()) + data.copyOf(CHUNK_SIZE))
    }

    fun finish() = ota(FINISH, byteArrayOf(TO_DEVICE))

    fun ota(command: Int, payload: ByteArray): ByteArray = frame(byteArrayOf(command.toByte()) + payload)

    fun transition(command: Int, payload: ByteArray): ByteArray =
        frame(byteArrayOf(HmFrame.MARKER.toByte(), command.toByte()) + payload)

    /** Reads a little-endian u32 from a reply payload. */
    fun u32(payload: ByteArray, at: Int): Long =
        (0 until 4).fold(0L) { acc, i -> acc or ((payload[at + i].toLong() and 0xFF) shl (8 * i)) }

    private fun frame(body: ByteArray): ByteArray {
        val size = 3 + body.size + 1
        val out = ByteArray(size)
        out[0] = HmFrame.MAGIC.toByte()
        out[1] = (size shr 8).toByte()
        out[2] = size.toByte()
        body.copyInto(out, 3)
        out[size - 1] = HmFrame.checksum(out, size - 1)
        return out
    }

    private fun le32(value: Long) = ByteArray(4) { (value shr (8 * it)).toByte() }
}
