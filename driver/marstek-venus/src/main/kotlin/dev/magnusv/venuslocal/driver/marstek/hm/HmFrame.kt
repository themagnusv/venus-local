package dev.magnusv.venuslocal.driver.marstek.hm

/**
 * A decoded frame. Wire format (normal): `73 LEN 23 CMD PAYLOAD.. XOR`, where LEN is the total
 * length and XOR covers every preceding byte. Firmware updates use two more shapes with a 2-byte
 * length ([Kind]); [encode] only builds normal frames.
 */
internal class HmFrame(val command: Int, val payload: ByteArray, val kind: Kind = Kind.Normal) {
    enum class Kind {
        Normal,

        /** `73 LEN_HI LEN_LO 23 CMD PAYLOAD.. XOR`: firmware-update activation only. */
        Transition,

        /** `73 LEN_HI LEN_LO CMD PAYLOAD.. XOR`: firmware-update transfer. */
        Ota,
    }

    fun encode(): ByteArray {
        val size = HEADER + payload.size + 1
        require(size <= 255) { "Payload too large: ${payload.size}" }
        val out = ByteArray(size)
        out[0] = MAGIC.toByte()
        out[1] = size.toByte()
        out[2] = MARKER.toByte()
        out[3] = command.toByte()
        payload.copyInto(out, HEADER)
        out[size - 1] = checksum(out, size - 1)
        return out
    }

    companion object {
        const val MAGIC = 0x73
        const val MARKER = 0x23
        private const val HEADER = 4

        fun checksum(bytes: ByteArray, length: Int): Byte {
            var x = 0
            for (i in 0 until length) x = x xor (bytes[i].toInt() and 0xFF)
            return x.toByte()
        }
    }
}
