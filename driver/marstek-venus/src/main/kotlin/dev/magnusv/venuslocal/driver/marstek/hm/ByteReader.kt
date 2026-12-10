package dev.magnusv.venuslocal.driver.marstek.hm

/** Little-endian, bounds-checked reads. Out-of-range reads return null instead of throwing. */
internal class ByteReader(private val bytes: ByteArray) {
    fun u8(offset: Int): Int? = bytes.getOrNull(offset)?.u8()

    fun bool(offset: Int): Boolean? = u8(offset)?.let { it == 1 }

    fun u16(offset: Int): Int? {
        if (offset < 0 || offset + 2 > bytes.size) return null
        return bytes[offset].u8() or (bytes[offset + 1].u8() shl 8)
    }

    fun i16(offset: Int): Int? = u16(offset)?.let { if (it >= 0x8000) it - 0x10000 else it }

    fun u32(offset: Int): Long? {
        if (offset < 0 || offset + 4 > bytes.size) return null
        var v = 0L
        for (i in 3 downTo 0) v = (v shl 8) or bytes[offset + i].u8().toLong()
        return v
    }

    fun ascii(offset: Int, length: Int): String? {
        if (offset < 0 || offset + length > bytes.size) return null
        return bytes.copyOfRange(offset, offset + length).decodeToString().trim('\u0000', ' ')
    }
}

internal fun le16(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte())
