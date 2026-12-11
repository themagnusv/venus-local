package dev.magnusv.venuslocal.core.device.change

import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.Capability
import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.FactoryReset
import dev.magnusv.venuslocal.core.device.capability.FirmwareUpdate
import dev.magnusv.venuslocal.core.device.capability.PassiveControl
import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.core.model.WorkMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The changes requested for one device, applied one at a time in the device's own scope.
 *
 * Screens submit changes here instead of calling capabilities themselves. A change therefore keeps
 * running when the user leaves the screen that started it, and every screen sees the same
 * [inFlight] list to show the value being applied and to lock the control meanwhile. Devices also
 * take one command at a time, so running changes in sequence matches the hardware.
 */
class DeviceChanges(
    private val capabilities: StateFlow<Capabilities>,
    scope: CoroutineScope,
    /** Applies changes somewhere else when that's better, e.g. through the home server; see [ChangeForwarder]. */
    private val forwarder: ChangeForwarder? = null,
) {
    /** A change that is waiting or being applied, oldest first. */
    data class InFlight(val change: Change, val running: Boolean)

    sealed interface Event {
        val change: Change

        data class Started(override val change: Change) : Event
        data class Finished(override val change: Change, val result: Result<Unit>) : Event
    }

    private class Entry(val change: Change, val outcome: CompletableDeferred<Result<Unit>>, var running: Boolean = false)

    private val lock = Any()
    private val queue = ArrayDeque<Entry>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var closed = false

    private val _inFlight = MutableStateFlow<List<InFlight>>(emptyList())
    val inFlight: StateFlow<List<InFlight>> = _inFlight.asStateFlow()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 32)

    /** Every start and finish, for app-wide progress and result messages. */
    val events: SharedFlow<Event> = _events.asSharedFlow()

    init {
        scope.launch {
            try {
                work()
            } finally {
                // The device was closed: nothing left here will run.
                val abandoned = synchronized(lock) {
                    closed = true
                    queue.toList().also { queue.clear() }
                }
                abandoned.forEach { it.outcome.complete(Result.failure(CancellationException("Device closed"))) }
                publish()
            }
        }
    }

    private suspend fun work() {
        for (signal in wake) {
            while (true) {
                val next = synchronized(lock) { queue.firstOrNull()?.also { it.running = true } } ?: break
                publish()
                _events.emit(Event.Started(next.change))
                val result = try {
                    forwarder?.forward(next.change) ?: apply(next.change, capabilities.value)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
                synchronized(lock) { queue.remove(next) }
                publish()
                next.outcome.complete(result)
                _events.emit(Event.Finished(next.change, result))
            }
        }
    }

    /**
     * Queues [change] and returns its outcome. A change for the same subject that hasn't started yet
     * is dropped in favour of this one; its outcome is a [ChangeSupersededException].
     */
    fun submit(change: Change): Deferred<Result<Unit>> {
        val entry = Entry(change, CompletableDeferred())
        val replaced = synchronized(lock) {
            if (closed) return CompletableDeferred(Result.failure(CancellationException("Device closed")))
            val waiting = queue.filter { !it.running && it.change.subject == change.subject }
            queue.removeAll(waiting)
            queue.addLast(entry)
            waiting
        }
        replaced.forEach { it.outcome.complete(Result.failure(ChangeSupersededException(change))) }
        publish()
        wake.trySend(Unit)
        return entry.outcome
    }

    private fun publish() {
        _inFlight.update { synchronized(lock) { queue.map { InFlight(it.change, it.running) } } }
    }

    private suspend fun apply(change: Change, capabilities: Capabilities): Result<Unit> = when (change) {
        is Change.SelectMode -> capabilities.require<WorkModeControl>().select(change.mode)
        is Change.SetToggle -> (capabilities.setting(change.setting) as? ToggleSetting ?: missing(change)).set(change.on)
        is Change.SetNumber -> when (val setting = capabilities.setting(change.setting)) {
            is NumberSetting -> setting.set(change.value)
            is ChoiceSetting -> setting.set(change.value)
            else -> missing(change)
        }
        is Change.SaveRule -> capabilities.require<ScheduleControl>().save(change.rule)
        is Change.DeleteRule -> capabilities.require<ScheduleControl>().delete(change.slot)
        is Change.StartTimedRun -> capabilities.require<PassiveControl>().run(change.power, change.duration)
        Change.StopTimedRun -> capabilities.require<PassiveControl>().stop()
        is Change.SetClock -> capabilities.require<ClockControl>().setTime(change.time)
        is Change.Reset -> capabilities.require<FactoryReset>().reset(change.kind)
        is Change.InstallFirmware -> capabilities.require<FirmwareUpdate>().install(change.image)
    }

    private inline fun <reified T : Capability> Capabilities.require(): T =
        get<T>() ?: throw UnsupportedOperationException("${T::class.simpleName} isn't available on this device")

    private fun missing(change: Change): Nothing = throw UnsupportedOperationException("$change isn't available on this device")
}

/**
 * Applies a change elsewhere instead of on this device's own capabilities, e.g. through the home
 * server, which then is the only one talking to the battery over its link. Changes still run one at a
 * time through the queue that forwards them.
 */
fun interface ChangeForwarder {
    /** The outcome, or null to apply [change] here as usual. */
    suspend fun forward(change: Change): Result<Unit>?
}

/** The newest waiting or running change for [subject], if any. */
fun List<DeviceChanges.InFlight>.latest(subject: ChangeSubject): Change? = lastOrNull { it.change.subject == subject }?.change

/** Whether anything for [subject] is waiting or being applied. */
fun List<DeviceChanges.InFlight>.isBusy(subject: ChangeSubject): Boolean = any { it.change.subject == subject }

/** The mode being applied, while a mode change is waiting or running. */
fun List<DeviceChanges.InFlight>.pendingMode(): WorkMode? = (latest(ChangeSubject.Mode) as? Change.SelectMode)?.mode

/** The value being applied to [setting] (Boolean for toggles, Int otherwise), while a change for it is in flight. */
fun List<DeviceChanges.InFlight>.pendingValue(setting: SettingId): Any? = when (val change = latest(ChangeSubject.Value(setting))) {
    is Change.SetToggle -> change.on
    is Change.SetNumber -> change.value
    else -> null
}
