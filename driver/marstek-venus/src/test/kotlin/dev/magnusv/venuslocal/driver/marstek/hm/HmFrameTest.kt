package dev.magnusv.venuslocal.driver.marstek.hm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected bytes come from docs/ble-protocol.md (several match a vendor capture byte-for-byte). */
class HmFrameTest {
    private fun hex(s: String) = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    @Test fun `state request`() = assertArrayEquals(hex("73 05 23 03 56"), HmFrame(0x03, byteArrayOf()).encode())

    @Test fun `manual mode`() = assertArrayEquals(hex("73 06 23 09 01 5E"), HmFrame(0x09, byteArrayOf(1)).encode())

    @Test fun `charge limit 2500`() =
        assertArrayEquals(hex("73 07 23 16 C4 09 8C"), HmFrame(0x16, HmRequests.watts(2500)).encode())

    @Test fun `local api on port 30000`() =
        assertArrayEquals(hex("73 08 23 28 01 30 75 34"), HmFrame(0x28, HmRequests.localApi(true, 30000)).encode())

    @Test fun `negative offset`() =
        assertArrayEquals(hex("73 07 23 55 CE FF 33"), HmFrame(0x55, HmRequests.signedWatts(-50)).encode())

    @Test fun `set time`() = assertArrayEquals(
        hex("73 0C 23 0B EA 07 0B 0E 0D 05 09 BE"),
        HmFrame(0x0B, HmRequests.time(java.time.LocalDateTime.of(2026, 11, 14, 13, 5, 9))).encode(),
    )

    @Test fun `reassembler handles split and packed frames`() {
        val r = HmReassembler()
        val a = HmFrame(0x16, HmRequests.watts(2500)).encode()
        val b = HmFrame(0x59, byteArrayOf(1)).encode()
        val stream = byteArrayOf(0x00, 0x11) + a + b
        assertEquals(0, r.feed(stream.copyOfRange(0, 5), 0).size)
        val frames = r.feed(stream.copyOfRange(5, stream.size), 10)
        assertEquals(listOf(0x16, 0x59), frames.map { it.command })
        assertArrayEquals(byteArrayOf(0xC4.toByte(), 0x09), frames[0].payload)
    }

    @Test fun `reassembler skips corrupt prefix`() {
        val good = HmFrame(0x03, byteArrayOf(1, 2, 3)).encode()
        val corrupt = byteArrayOf(0x73, 0x08, 0x23, 0x03, 9, 9)
        val frames = HmReassembler().feed(corrupt + good, 0)
        assertEquals(1, frames.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), frames[0].payload)
    }

    @Test fun `stale partial frame is dropped`() {
        val r = HmReassembler()
        val f = HmFrame(0x59, byteArrayOf(1)).encode()
        r.feed(f.copyOfRange(0, 3), 0)
        assertEquals(0, r.feed(f.copyOfRange(3, f.size), 5_000).size)
        assertEquals(1, r.feed(f, 5_001).size)
    }
}
