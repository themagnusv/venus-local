package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.core.device.driver.MqttReading
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One battery's MQTT link through the home hub. Reads the hub's copy of the battery's status every
 * [PULL_MILLIS] while the app is in the foreground (the hub asks the battery every 15 s), and sends
 * changes. The hub queues every request, so this never talks to the battery directly.
 */
internal class MqttLink(
    private val deviceKey: String,
    private val relay: MqttRelay,
    scope: CoroutineScope,
    foreground: StateFlow<Boolean>,
    private val log: (String) -> Unit,
) {
    private val _status = MutableStateFlow<MqttStatus?>(null)
    /** Last status the battery reported over MQTT. */
    val status: StateFlow<MqttStatus?> = _status.asStateFlow()

    private val _reading = MutableStateFlow<Pair<MqttStatus, java.time.Instant>?>(null)
    /** [status] with the time the battery sent it. */
    val reading: StateFlow<Pair<MqttStatus, java.time.Instant>?> = _reading.asStateFlow()

    private val _online = MutableStateFlow(false)
    /** The hub is reachable and the battery answers it. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    private val _available = MutableStateFlow(false)
    /** The hub has an MQTT link to this battery at all; stays true once seen. */
    val available: StateFlow<Boolean> = _available.asStateFlow()

    private val _checked = MutableStateFlow(false)
    /** The hub has been asked at least once, so [online] means something. */
    val checked: StateFlow<Boolean> = _checked.asStateFlow()

    /** One change at a time from this phone; the hub serialises across phones. */
    private val sending = Mutex()

    init {
        scope.launch {
            foreground.collectLatest { visible ->
                while (visible && isActive) {
                    refresh()
                    delay(PULL_MILLIS)
                }
            }
        }
    }

    /** Fetches the hub's latest copy of the status. */
    suspend fun refresh() {
        try {
            val reading = relay.status(deviceKey)
            if (reading == null) {
                _online.value = false
                return
            }
            apply(reading)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (_online.value) log("mqtt: hub unreachable: ${e.message}")
            _online.value = false
        } finally {
            _checked.value = true
        }
    }

    /**
     * Sends [payload] once and checks the status read right after it with [applied] (null = the
     * status doesn't show this value). Fails when the battery didn't answer at all or the status
     * shows something else; never resends, which is what wedges firmware 148.
     */
    suspend fun write(payload: String, applied: (MqttStatus) -> Boolean?): Unit = sending.withLock {
        log("mqtt: $payload")
        val reply = relay.send(deviceKey, payload)
        reply.status?.let(::apply)
        val status = reply.status?.let { _status.value }
        when {
            status != null -> if (applied(status) == false) throw MqttRejectedException()
            reply.answer == null -> error("The battery didn't answer; the next reading shows whether the change took")
            // Answered, but the read-back went unanswered (the battery skips one now and then).
            else -> log("mqtt: $payload answered '${reply.answer}', not confirmed yet")
        }
    }

    /** Takes a reading unless it's older than the one already taken (a refresh racing a write's read-back). */
    @Synchronized
    private fun apply(reading: MqttReading) {
        _online.value = reading.online
        _available.value = true
        val newest = _reading.value?.second
        if (newest != null && newest.isAfter(reading.at)) return
        val parsed = MqttStatus.parse(reading.payload)
        if (newest != reading.at) _reading.value = parsed to reading.at
        _status.value = parsed
    }

    companion object {
        /** Only the hub is asked, never the battery, so this can be quick. */
        private const val PULL_MILLIS = 5_000L

        /** The battery's Bluetooth MAC without separators, e.g. `0a1b2c3de4f5`: how the hub knows it. */
        fun key(bluetoothAddress: String?): String? =
            bluetoothAddress?.replace(":", "")?.lowercase()?.takeIf { it.length == 12 }
    }
}

/** The status read after a change shows a different value. */
internal class MqttRejectedException : IllegalStateException("The battery didn't take the change")
