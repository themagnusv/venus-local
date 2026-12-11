package dev.magnusv.venuslocal.driver.marstek.ble

import dev.magnusv.venuslocal.core.device.link.BleLink
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.hm.HmFrame
import dev.magnusv.venuslocal.driver.marstek.hm.HmReassembler
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.ota.OtaPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One open Bluetooth conversation with a Venus. Owns framing, request/response matching (by command
 * byte; the protocol has no sequence numbers) and the STATE poll, which also keeps the link from
 * idling out. Timings: docs/ble-protocol.md §1.6, §2.5.
 *
 * Exactly one command is on the air at a time: each waits for the battery's reply (or a timeout)
 * plus a short gap before the next goes out. Firmware 148 locks up and reboots when commands pile up
 * (docs/ble-protocol.md §8).
 */
internal class HmSession(
    private val link: BleLink,
    private val model: VenusModel,
    parent: CoroutineScope,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
    private val reassembler = HmReassembler()
    private val exchangeLock = Mutex()
    private var lastExchangeAt = 0L
    private val pollRequests = Channel<Unit>(Channel.CONFLATED)

    private val _frames = MutableSharedFlow<HmFrame>(extraBufferCapacity = 64)
    val frames: SharedFlow<HmFrame> = _frames

    private val _runtime = MutableStateFlow<RuntimeInfo?>(null)
    val runtime: StateFlow<RuntimeInfo?> = _runtime.asStateFlow()

    /** Every STATE reading as it arrives, including ones equal to the last. */
    private val stateUpdates = MutableSharedFlow<RuntimeInfo>(extraBufferCapacity = 8)

    val connected: StateFlow<Boolean> get() = link.connected

    fun start() {
        scope.launch {
            link.incoming.collect { chunk ->
                if (!transferring) log("BLE <- ${chunk.hex()}")
                for (frame in reassembler.feed(chunk)) {
                    if (frame.command == HmCommand.STATE && frame.kind == HmFrame.Kind.Normal) {
                        runCatching { RuntimeInfo.parse(frame.payload, model) }
                            .onSuccess { _runtime.value = it; stateUpdates.emit(it) }
                            .onFailure { log("STATE parse failed (${frame.payload.size} B): $it") }
                    }
                    _frames.emit(frame)
                }
            }
        }
        scope.launch {
            delay(SETTLE_MILLIS)
            while (isActive) {
                // The vendor app sends STATE with a 0x01 argument; some firmware ignores the bare form.
                runCatching { exchange(HmCommand.STATE, STATE_ARGUMENT, REPLY_TIMEOUT_MILLIS) }
                withTimeoutOrNull(POLL_MILLIS) { pollRequests.receive() }
            }
        }
    }

    /** Ask for a STATE update now (read-after-write). */
    fun pollNow() {
        pollRequests.trySend(Unit)
    }

    /**
     * Sends a write once and waits for the battery's acknowledgement (an echo of the command byte).
     * Never resent: a lost frame is better reported than repeated. Returns whether it was acknowledged;
     * some writes (power class on Control 148, factory reset, Bluetooth off) are never acknowledged.
     * [sensitive] frames (credentials) are never written to the log.
     */
    suspend fun send(command: Int, payload: ByteArray = EMPTY, sensitive: Boolean = false): Boolean =
        exchange(command, payload, ACK_TIMEOUT_MILLIS, sensitive) != null

    /**
     * Sends a read and returns the payload of the first reply carrying the same command byte. Reads
     * are safe to repeat, so an unanswered one is retried up to [attempts] times.
     */
    suspend fun request(
        command: Int,
        payload: ByteArray = EMPTY,
        timeoutMillis: Long = REPLY_TIMEOUT_MILLIS,
        attempts: Int = 3,
        sensitive: Boolean = false,
    ): ByteArray {
        repeat(attempts) {
            exchange(command, payload, timeoutMillis, sensitive)?.let { return it }
        }
        throw LinkException(LinkProblem.ConnectionFailed, "No reply to command 0x%02X".format(command))
    }

    /** Waits for a STATE reading that satisfies [predicate], asking for one now. */
    suspend fun awaitRuntime(timeoutMillis: Long = 7_500, predicate: (RuntimeInfo) -> Boolean): Boolean =
        withTimeoutOrNull(timeoutMillis) {
            stateUpdates.onSubscription { pollNow() }.first(predicate)
            true
        } ?: false

    /**
     * Gives [block] the link to itself for a firmware update: no other command (STATE poll included)
     * goes out until it returns. Update frames are written without the usual gap.
     */
    suspend fun <T> exclusive(block: suspend (OtaPort) -> T): T = exchangeLock.withLock {
        val wait = lastExchangeAt + GAP_MILLIS - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        transferring = true
        link.setFastLink(true)
        try {
            block(otaPort)
        } finally {
            transferring = false
            link.setFastLink(false)
            lastExchangeAt = System.currentTimeMillis()
        }
    }

    /** While true, raw traffic isn't logged: a transfer is thousands of frames. */
    @Volatile
    private var transferring = false

    private val otaPort = object : OtaPort {
        override val frames: SharedFlow<HmFrame> get() = this@HmSession.frames
        override val mtu: Int get() = link.mtu
        override val connected: StateFlow<Boolean> get() = link.connected
        override fun log(message: String) = this@HmSession.log(message)

        override suspend fun write(frame: ByteArray) {
            link.write(frame, withResponse = false)
            delay(OTA_TX_GAP_MILLIS)
        }
    }

    /** Sends one frame and waits up to [timeoutMillis] for the reply; null if none came. */
    private suspend fun exchange(command: Int, payload: ByteArray, timeoutMillis: Long, sensitive: Boolean = false): ByteArray? =
        exchangeLock.withLock {
            val wait = lastExchangeAt + GAP_MILLIS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            try {
                coroutineScope {
                    val waiter = async(start = CoroutineStart.UNDISPATCHED) { frames.first { it.command == command && it.kind == HmFrame.Kind.Normal } }
                    val frame = HmFrame(command, payload).encode()
                    log(if (sensitive) "BLE -> cmd 0x%02x (%d B, redacted)".format(command, payload.size) else "BLE -> ${frame.hex()}")
                    link.write(frame, withResponse = true)
                    withTimeoutOrNull(timeoutMillis) { waiter.await() }.also { waiter.cancel() }?.payload
                }
            } finally {
                lastExchangeAt = System.currentTimeMillis()
            }
        }

    override fun close() {
        scope.cancel()
        runCatching { link.close() }
    }

    private companion object {
        val EMPTY = ByteArray(0)
        val STATE_ARGUMENT = byteArrayOf(0x01)
        const val SETTLE_MILLIS = 1_500L
        const val POLL_MILLIS = 5_000L
        const val REPLY_TIMEOUT_MILLIS = 3_000L
        const val ACK_TIMEOUT_MILLIS = 1_500L
        /** Quiet time between the end of one exchange and the next command. */
        const val GAP_MILLIS = 300L
        /** Pause after each firmware-update write, as in the reference client. */
        const val OTA_TX_GAP_MILLIS = 25L
    }
}

private fun ByteArray.hex() = joinToString(" ") { "%02x".format(it) }
