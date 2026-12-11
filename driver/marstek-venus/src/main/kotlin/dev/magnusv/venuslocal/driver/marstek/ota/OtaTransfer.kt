package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.core.device.capability.FirmwareException
import dev.magnusv.venuslocal.core.device.capability.FirmwareFailure
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.driver.marstek.hm.HmFrame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Timeouts and retries of a direct Bluetooth transfer, exactly as in the reference client
 * (marstek-ble-control, `OtaTimings.ts`, DIRECT), whose transfer users have run on real hardware.
 * Keep them in step.
 */
internal data class OtaTimings(
    val activateAckMillis: Long = 3_000,
    val modeSwitchMillis: Long = 1_500,
    val discoverAckMillis: Long = 2_000,
    val discoverAttempts: Int = 3,
    val discoverRetryGapMillis: Long = 1_000,
    val sizeAckMillis: Long = 5_000,
    val chunkAckMillis: Long = 1_500,
    val chunkAttempts: Int = 3,
    val chunkRetryGapMillis: Long = 100,
    val finishAckMillis: Long = 3_000,
)

/**
 * Sends one firmware image the way the reference client does (`OtaManager.run`, docs/ble-protocol.md
 * §5.3): activate update mode, announce the part, size and checksum, then 128-byte chunks
 * stop-and-wait, then finish. Every step waits for the
 * battery's matching acknowledgement. Only unanswered steps are retried; a refusal ends the run.
 * There is no resume: a failed run starts over.
 */
internal class OtaTransfer(
    private val port: OtaPort,
    private val timings: OtaTimings = OtaTimings(),
) {
    private class Timeout(command: Int) : Exception("No acknowledgement for 0x%02X".format(command))

    private enum class Verdict { Accept, Ignore }

    /** [onProgress] gets the bytes acknowledged so far. Throws [FirmwareException]. */
    suspend fun run(image: ByteArray, part: FirmwarePart, onProgress: (Int) -> Unit) {
        if (port.mtu < OtaFrames.MIN_MTU) {
            throw FirmwareException(FirmwareFailure.Bluetooth, "MTU ${port.mtu} is below ${OtaFrames.MIN_MTU}")
        }
        val checksum = FirmwareAnalysis.checksum(image)
        try {
            activate()
            delay(timings.modeSwitchMillis)
            discover(part)
            sendSize(image.size, checksum)
            sendChunks(image, onProgress)
            finish()
        } catch (e: Timeout) {
            throw FirmwareException(FirmwareFailure.NoAnswer, e.message ?: "No answer", e)
        } catch (e: LinkException) {
            throw FirmwareException(FirmwareFailure.Bluetooth, e.message ?: "Link lost", e)
        }
    }

    private suspend fun activate() {
        port.log("Firmware update: activating update mode")
        port.write(OtaFrames.activate())
        delay(100)
        exchange(OtaFrames.transitionActivate(), OtaFrames.ACTIVATE_ACK, timings.activateAckMillis) { p ->
            refuseUnless(p.size == 2 && p[0].u8() == 0x01 && p[1].u8() == 0xAA, "update mode refused")
            Verdict.Accept
        }
    }

    private suspend fun discover(part: FirmwarePart) {
        retrying(timings.discoverAttempts, timings.discoverRetryGapMillis) {
            exchange(OtaFrames.discover(part.typeFlag), OtaFrames.DISCOVER, timings.discoverAckMillis) { p ->
                requireReply(p, 7)
                refuseUnless(p[5].u8() == 0x01 && p[6].u8() == 0xAA, "update target refused")
                // A partly received earlier image; the battery must start over (a restart clears it).
                refuseUnless(OtaFrames.u32(p, 1) == 0L, "battery offers to resume at ${OtaFrames.u32(p, 1)}")
                Verdict.Accept
            }
        }
        port.log("Firmware update: target ${part.name} accepted")
    }

    private suspend fun sendSize(size: Int, checksum: Long) {
        exchange(OtaFrames.size(size, checksum), OtaFrames.SIZE, timings.sizeAckMillis) { p ->
            requireReply(p, 9)
            refuseUnless(OtaFrames.u32(p, 1) == size.toLong() && OtaFrames.u32(p, 5) == checksum, "size or checksum echo differs")
            Verdict.Accept
        }
        port.log("Firmware update: $size bytes, checksum %08x accepted".format(checksum))
    }

    private suspend fun sendChunks(image: ByteArray, onProgress: (Int) -> Unit) {
        val total = (image.size + OtaFrames.CHUNK_SIZE - 1) / OtaFrames.CHUNK_SIZE
        var lastLogged = -1
        for (index in 0 until total) {
            val offset = index * OtaFrames.CHUNK_SIZE
            val end = minOf(offset + OtaFrames.CHUNK_SIZE, image.size)
            val frame = OtaFrames.chunk(offset, image.copyOfRange(offset, end))
            retrying(timings.chunkAttempts, timings.chunkRetryGapMillis) {
                exchange(frame, OtaFrames.CHUNK, timings.chunkAckMillis) { p ->
                    requireReply(p, 5)
                    val acked = OtaFrames.u32(p, 1)
                    when {
                        acked < offset -> Verdict.Ignore // late acknowledgement of an earlier chunk
                        acked == offset.toLong() -> Verdict.Accept
                        else -> refuse("acknowledged offset $acked, sent $offset")
                    }
                }
            }
            onProgress(end)
            val percent = (index + 1) * 100 / total
            if (percent % 10 == 0 && percent != lastLogged) {
                lastLogged = percent
                port.log("Firmware update: $percent % (${index + 1}/$total chunks)")
            }
        }
    }

    private suspend fun finish() {
        exchange(OtaFrames.finish(), OtaFrames.FINISH, timings.finishAckMillis) { p ->
            // Anything but 0x01: checksum mismatch or failed image validation; the battery doesn't say which.
            refuseUnless(p.size == 2 && p[0].u8() == 0x00 && p[1].u8() == 0x01, "image rejected (${p.hex()})")
            Verdict.Accept
        }
        port.log("Firmware update: image accepted, battery installs and restarts")
    }

    /** Retries [block] on timeouts only. */
    private suspend fun retrying(attempts: Int, gapMillis: Long, block: suspend () -> Unit) {
        repeat(attempts) { attempt ->
            try {
                return block()
            } catch (e: Timeout) {
                if (attempt == attempts - 1) throw e
                port.log("Firmware update: ${e.message}, retrying")
                delay(gapMillis)
            }
        }
    }

    /**
     * Writes [frame] and waits for an update-shaped reply with [command] that [validate] accepts.
     * Listens before writing, so a fast reply isn't missed. Throws [Timeout] if none arrives.
     */
    private suspend fun exchange(frame: ByteArray, command: Int, timeoutMillis: Long, validate: (ByteArray) -> Verdict) {
        if (!port.connected.value) throw FirmwareException(FirmwareFailure.Bluetooth, "Link lost")
        coroutineScope {
            val reply = async(start = CoroutineStart.UNDISPATCHED) {
                port.frames.first { it.command == command && it.kind != HmFrame.Kind.Normal && validate(it.payload) == Verdict.Accept }
            }
            val done = withTimeoutOrNull(timeoutMillis) {
                port.write(frame)
                reply.await()
            }
            reply.cancel()
            if (done == null) {
                if (!port.connected.value) throw FirmwareException(FirmwareFailure.Bluetooth, "Link lost")
                throw Timeout(command)
            }
        }
    }

    private fun requireReply(payload: ByteArray, size: Int) =
        refuseUnless(payload.size == size && payload[0].u8() == 0x00, "malformed reply (${payload.hex()})")

    private fun refuseUnless(ok: Boolean, why: String) {
        if (!ok) refuse(why)
    }

    private fun refuse(why: String): Nothing = throw FirmwareException(FirmwareFailure.Refused, why)
}

private fun Byte.u8() = toInt() and 0xFF

private fun ByteArray.hex() = joinToString(" ") { "%02x".format(it) }
