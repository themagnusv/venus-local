package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.core.device.capability.FirmwareException
import dev.magnusv.venuslocal.core.device.capability.FirmwareFailure
import dev.magnusv.venuslocal.driver.marstek.hm.HmFrame
import dev.magnusv.venuslocal.driver.marstek.hm.HmReassembler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class OtaTransferTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val fast = OtaTimings(
        activateAckMillis = 300, modeSwitchMillis = 10, discoverAckMillis = 200, discoverRetryGapMillis = 10,
        sizeAckMillis = 300, chunkAckMillis = 200, chunkRetryGapMillis = 10, finishAckMillis = 300,
    )

    /** A battery in update mode, answering as in the vendor-app capture. */
    private inner class FakeBattery(
        override val mtu: Int = 247,
        val activateReply: ByteArray = hex("01 AA"),
        val finishStatus: Int = 0x01,
        /** Chunk offsets whose first acknowledgement is lost. */
        val dropFirstAck: Set<Int> = emptySet(),
        /** Chunk offsets preceded by a late acknowledgement of the previous chunk. */
        val staleBefore: Set<Int> = emptySet(),
        val silent: Boolean = false,
    ) : OtaPort {
        override val frames = MutableSharedFlow<HmFrame>(extraBufferCapacity = 64)
        override val connected = MutableStateFlow(true)
        private val reassembler = HmReassembler()
        private val dropped = mutableSetOf<Int>()
        var size = 0
        var received = ByteArray(0)
        val chunkWrites = mutableListOf<Int>()

        override fun log(message: String) = Unit

        override suspend fun write(frame: ByteArray) {
            if (silent) return
            val cmd = if (frame[3].toInt() == 0x23) frame[4].toInt() and 0xFF else frame[3].toInt() and 0xFF
            val p = frame.copyOfRange(if (frame[3].toInt() == 0x23) 5 else 4, frame.size - 1)
            when (cmd) {
                OtaFrames.ACTIVATE -> Unit // no answer, as captured
                OtaFrames.TRANSITION_ACTIVATE -> reply(OtaFrames.transition(OtaFrames.ACTIVATE_ACK, activateReply))
                OtaFrames.DISCOVER -> reply(OtaFrames.ota(cmd, hex("00 00 00 00 00 01 AA")))
                OtaFrames.SIZE -> {
                    size = OtaFrames.u32(p, 1).toInt()
                    received = ByteArray(size)
                    reply(OtaFrames.ota(cmd, byteArrayOf(0) + p.copyOfRange(1, 9)))
                }
                OtaFrames.CHUNK -> {
                    val offset = OtaFrames.u32(p, 1).toInt()
                    chunkWrites += offset
                    p.copyOfRange(5, 5 + minOf(OtaFrames.CHUNK_SIZE, size - offset)).copyInto(received, offset)
                    if (offset in dropFirstAck && dropped.add(offset)) return
                    if (offset in staleBefore) reply(ack(offset - OtaFrames.CHUNK_SIZE))
                    reply(ack(offset))
                }
                OtaFrames.FINISH -> reply(OtaFrames.ota(cmd, byteArrayOf(0, finishStatus.toByte())))
            }
        }

        private fun ack(offset: Int) = OtaFrames.ota(OtaFrames.CHUNK, byteArrayOf(0) + ByteArray(4) { (offset shr (8 * it)).toByte() })

        /** Replies arrive asynchronously, in order, through the same reassembler the session uses. */
        private val outbox = Channel<ByteArray>(Channel.UNLIMITED).also { box ->
            scope.launch { for (raw in box) reassembler.feed(raw).forEach { frames.emit(it) } }
        }

        private fun reply(raw: ByteArray) {
            outbox.trySend(raw)
        }
    }

    private fun image(size: Int = 1000) = ByteArray(size) { (it * 31 + 7).toByte() }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun sendsTheWholeImage() = runBlocking {
        val battery = FakeBattery()
        val img = image()
        val progress = mutableListOf<Int>()
        OtaTransfer(battery, fast).run(img, FirmwarePart.Control) { progress += it }
        assertArrayEquals(img, battery.received)
        assertEquals(8, battery.chunkWrites.size) // ceil(1000 / 128)
        assertEquals(1000, progress.last())
    }

    @Test
    fun lostAcknowledgementIsRetriedAndLateOnesIgnored() = runBlocking {
        val battery = FakeBattery(dropFirstAck = setOf(256), staleBefore = setOf(512))
        val img = image()
        OtaTransfer(battery, fast).run(img, FirmwarePart.Control) {}
        assertArrayEquals(img, battery.received)
        assertEquals(2, battery.chunkWrites.count { it == 256 })
        assertEquals(1, battery.chunkWrites.count { it == 512 })
    }

    @Test
    fun refusals() = runBlocking {
        expect(FirmwareFailure.Refused) { OtaTransfer(FakeBattery(activateReply = hex("00 AA")), fast).run(image(), FirmwarePart.Control) {} }
        expect(FirmwareFailure.Refused) { OtaTransfer(FakeBattery(finishStatus = 0x00), fast).run(image(), FirmwarePart.Control) {} }
        expect(FirmwareFailure.NoAnswer) { OtaTransfer(FakeBattery(silent = true), fast).run(image(), FirmwarePart.Control) {} }
        expect(FirmwareFailure.Bluetooth) { OtaTransfer(FakeBattery(mtu = 23), fast).run(image(), FirmwarePart.Control) {} }
    }

    private suspend fun expect(reason: FirmwareFailure, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected $reason")
        } catch (e: FirmwareException) {
            assertEquals(reason, e.reason)
        }
    }
}
