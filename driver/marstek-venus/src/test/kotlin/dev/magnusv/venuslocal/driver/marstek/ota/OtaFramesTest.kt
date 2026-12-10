package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.driver.marstek.hm.HmFrame
import dev.magnusv.venuslocal.driver.marstek.hm.HmReassembler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected bytes are from the vendor-app capture (docs/ble-protocol.md §5.2). */
class OtaFramesTest {
    @Test
    fun framesMatchCapture() {
        assertArrayEquals(hex("73 00 06 54 10 31"), OtaFrames.activate())
        assertArrayEquals(hex("73 00 07 23 10 AA ED"), OtaFrames.transitionActivate())
        assertArrayEquals(hex("73 00 0B 3A 10 D7 00 03 AA BB 97"), OtaFrames.discover(FirmwarePart.Bms.typeFlag))
        assertArrayEquals(hex("73 00 0B 3A 10 D7 00 00 AA BB 94"), OtaFrames.discover(FirmwarePart.Control.typeFlag))
        assertArrayEquals(hex("73 00 0E 50 10 00 20 01 00 1B A6 92 FF CC"), OtaFrames.size(0x00012000, 0xFF92A61BL))
        assertArrayEquals(hex("73 00 06 52 10 37"), OtaFrames.finish())
    }

    @Test
    fun lastChunkIsPaddedAndFitsMinMtu() {
        val frame = OtaFrames.chunk(256, byteArrayOf(1, 2, 3))
        assertEquals(138, frame.size)
        assertEquals(OtaFrames.LARGEST_FRAME, frame.size)
        assertArrayEquals(hex("73 00 8A 51 10 00 01 00 00 01 02 03"), frame.copyOf(12))
        assertEquals(0, frame[136].toInt())
        assertEquals(141, OtaFrames.MIN_MTU)
    }

    @Test
    fun reassemblerKeepsUpdateReplies() {
        val r = HmReassembler()
        // Activation ack, discover ack and size ack from the capture, in one notification.
        val frames = r.feed(hex("73 00 08 23 00 01 AA F3") + hex("73 00 0C 3A 00 00 00 00 00 01 AA EE") + hex("73 00 0E 50 00 00 20 01 00 1B A6 92 FF DC"))
        assertEquals(listOf(HmFrame.Kind.Transition, HmFrame.Kind.Ota, HmFrame.Kind.Ota), frames.map { it.kind })
        assertEquals(listOf(0x00, 0x3A, 0x50), frames.map { it.command })
        assertArrayEquals(hex("01 AA"), frames[0].payload)
        assertEquals(0x00012000L, OtaFrames.u32(frames[2].payload, 1))
        assertEquals(0xFF92A61BL, OtaFrames.u32(frames[2].payload, 5))
    }
}

internal fun hex(s: String) = s.split(' ').filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()
