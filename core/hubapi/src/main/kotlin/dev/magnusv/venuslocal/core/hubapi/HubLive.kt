package dev.magnusv.venuslocal.core.hubapi

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/**
 * The hub's current view of each battery, shared by every screen so the dashboard, the statistics
 * menu and its pages show the same numbers: today's energy as the hub counts it (backup socket
 * included, which the battery's own day counter leaves out) and the latest BMS reading. Each is
 * read while some screen watches it, every [periodMillis], and again on [refresh]; screens that
 * appear later get the value already held.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HubLive(private val hub: HubConnection, private val scope: CoroutineScope, private val periodMillis: Long = 60_000) {
    /**
     * What the hub holds for one battery; null parts aren't known (no hub, nothing recorded,
     * unreachable). [pending]: a hub is set up but hasn't answered yet, so screens wait for its
     * numbers instead of showing others that would be replaced a moment later.
     */
    data class Snapshot(val today: EnergyDto? = null, val bms: BmsDto? = null, val pending: Boolean = false)

    private class Entry(val nudge: MutableStateFlow<Int>, val state: StateFlow<Snapshot>)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val held = ConcurrentHashMap<String, Snapshot>()

    fun of(deviceId: String): StateFlow<Snapshot> = entry(deviceId).state

    /** Reads again now, e.g. on pull-to-refresh or after the user changed something. */
    fun refresh(deviceId: String) {
        entry(deviceId).nudge.value++
    }

    private fun entry(deviceId: String): Entry = entries.getOrPut(deviceId) {
        val nudge = MutableStateFlow(0)
        val state = combine(hub.settings, nudge) { settings, _ -> settings }
            .flatMapLatest { settings ->
                flow {
                    if (settings == null) { emit(Snapshot()); return@flow }
                    val client = HubClient(settings.address, settings.token)
                    while (true) {
                        val previous = held[deviceId] ?: Snapshot()
                        val fresh = Snapshot(
                            // A failed read keeps what was there: a hiccup shouldn't blank the screens.
                            today = runCatching { client.energy(deviceId, StatsPeriod.Day, LocalDate.now()) }.getOrElse { previous.today },
                            bms = runCatching { client.bmsLatest(deviceId) }.getOrElse { previous.bms },
                        )
                        held[deviceId] = fresh
                        emit(fresh)
                        delay(periodMillis)
                    }
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), held[deviceId] ?: Snapshot(pending = hub.settings.value != null))
        Entry(nudge, state)
    }

    private companion object {
        const val STOP_AFTER_MILLIS = 5_000L
    }
}

/** The warmest cell sensor, else the BMS board: the battery's temperature in one number. */
val BmsDto.temperatureC: Double? get() = cellTempsC.maxOrNull() ?: bmsTempC
