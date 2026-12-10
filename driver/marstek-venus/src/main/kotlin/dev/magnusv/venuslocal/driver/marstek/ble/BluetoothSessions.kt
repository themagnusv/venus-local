package dev.magnusv.venuslocal.driver.marstek.ble

import dev.magnusv.venuslocal.core.device.ConfigSession
import dev.magnusv.venuslocal.core.device.link.BleConnector
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.device.link.GattProfile
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/**
 * Opens the Bluetooth link on demand and keeps it while anyone holds a [ConfigSession]: every screen
 * of the battery does, so the link stays open while it's in use, as with the browser clients. When
 * the last holder lets go, the link stays up for a grace period (a quick app switch shouldn't
 * reconnect), then closes so the battery's Bluetooth is free for other clients.
 */
internal class BluetoothSessions(
    private var address: String?,
    private val model: VenusModel,
    private val connector: BleConnector,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
) {
    private val holders = AtomicInteger(0)
    private var worker: Job? = null
    private var closer: Job? = null

    private val _state = MutableStateFlow<ConfigLinkState>(ConfigLinkState.Idle)
    val state: StateFlow<ConfigLinkState> = _state.asStateFlow()

    private val _session = MutableStateFlow<HmSession?>(null)
    val session: StateFlow<HmSession?> = _session.asStateFlow()

    fun acquire(): ConfigSession {
        holders.incrementAndGet()
        synchronized(this) {
            closer?.cancel()
            closer = null
            if (worker?.isActive != true) worker = scope.launch { maintain() }
        }
        var released = false
        return ConfigSession {
            synchronized(this) {
                if (released) return@ConfigSession
                released = true
                if (holders.decrementAndGet() == 0) scheduleClose()
            }
        }
    }

    /**
     * Runs [block] on a live session, connecting first if needed. Transient failures are retried
     * within the budget; problems only the user can fix (permission, radio off) fail immediately.
     */
    suspend fun <T> withSession(block: suspend (HmSession) -> T): T {
        val lease = acquire()
        try {
            val ready = withTimeoutOrNull(CONNECT_BUDGET_MILLIS) {
                combine(state, session) { s, live -> s to live }
                    .first { (s, live) -> live != null || (s as? ConfigLinkState.Unavailable)?.reason in USER_FIXABLE }
            }
            val live = ready?.second
                ?: throw LinkException((state.value as? ConfigLinkState.Unavailable)?.reason ?: LinkProblem.ConnectionFailed)
            return block(live)
        } finally {
            lease.close()
        }
    }

    private suspend fun maintain() {
        var retry = RETRY_MILLIS
        while (scope.isActive && holders.get() > 0) {
            _state.value = ConfigLinkState.Connecting
            try {
                val target = address ?: findAddress()
                val link = connector.connect(target, PROFILE)
                val session = HmSession(link, model, scope, log).also { it.start() }
                _session.value = session
                _state.value = ConfigLinkState.Ready
                retry = RETRY_MILLIS
                session.connected.first { !it }
                session.close()
                _session.value = null
            } catch (e: LinkException) {
                log("Bluetooth: ${e.problem} ${e.message}")
                _session.value = null
                _state.value = ConfigLinkState.Unavailable(e.problem)
                // Out of range or switched off: back off instead of scanning every few seconds.
                delay(retry)
                retry = (retry * 2).coerceAtMost(MAX_RETRY_MILLIS)
            }
        }
        _state.value = ConfigLinkState.Idle
    }

    /**
     * Whether the battery is advertising, by listening only (nothing is sent to it): true when heard
     * within [SCAN_MILLIS], false when not, null when the phone can't scan (radio off, no permission)
     * or a link is open (the battery doesn't advertise while connected).
     */
    suspend fun advertising(): Boolean? {
        if (_session.value != null) return null
        val prefix = "MST_${model.bleCode ?: return null}_"
        return try {
            withTimeoutOrNull(SCAN_MILLIS) {
                connector.scan(listOf(prefix)).firstOrNull { ad -> address?.let { ad.address.equals(it, ignoreCase = true) } ?: true }
            } != null
        } catch (e: LinkException) {
            null
        }
    }

    private suspend fun findAddress(): String {
        val prefix = "MST_${model.bleCode ?: throw LinkException(LinkProblem.NotFound)}_"
        val found = withTimeoutOrNull(SCAN_MILLIS) { connector.scan(listOf(prefix)).firstOrNull() }
            ?: throw LinkException(LinkProblem.NotFound)
        address = found.address
        return found.address
    }

    private fun scheduleClose() {
        closer = scope.launch {
            delay(GRACE_MILLIS)
            if (holders.get() > 0) return@launch
            worker?.cancel()
            _session.value?.close()
            _session.value = null
            _state.value = ConfigLinkState.Idle
        }
    }

    private companion object {
        val PROFILE = GattProfile(
            service = "0000ff00-0000-1000-8000-00805f9b34fb",
            writeCharacteristic = "0000ff01-0000-1000-8000-00805f9b34fb",
            notifyCharacteristic = "0000ff02-0000-1000-8000-00805f9b34fb",
        )
        val USER_FIXABLE = setOf(LinkProblem.PermissionMissing, LinkProblem.RadioOff)
        const val CONNECT_BUDGET_MILLIS = 30_000L
        const val RETRY_MILLIS = 4_000L
        const val MAX_RETRY_MILLIS = 60_000L
        const val GRACE_MILLIS = 15_000L
        const val SCAN_MILLIS = 10_000L
    }
}

