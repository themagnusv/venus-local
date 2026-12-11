package dev.magnusv.venuslocal.feature.mode

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.capability.PassiveControl
import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.core.model.WorkMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * Screen state for modes and rules. Only the user's unapplied pick lives here; changes go through
 * the device's [DeviceChanges], so they finish and report back even if this screen is left.
 */
internal class ModeViewModel(val device: Device, private val changes: DeviceChanges) : ViewModel() {
    private val capabilities get() = device.capabilities.value
    val modes: WorkModeControl? get() = capabilities.get()
    val schedule: ScheduleControl? get() = capabilities.get()
    val passive: PassiveControl? get() = capabilities.get()

    /** The mode the user picked but hasn't applied yet; null = nothing picked. */
    private val _picked = MutableStateFlow<WorkMode?>(null)
    val picked: StateFlow<WorkMode?> = _picked.asStateFlow()

    init {
        // The rule list comes over Bluetooth or, through the home hub, over MQTT; load it once either is up.
        viewModelScope.launch {
            combine(device.configLink, device.remoteControl) { link, remote -> link == ConfigLinkState.Ready || remote }.first { it }
            schedule?.reload()
        }
    }

    fun reloadSchedule() {
        val control = schedule ?: return
        viewModelScope.launch { control.reload() }
    }

    fun pick(mode: WorkMode) {
        _picked.value = mode.takeIf { it != modes?.current?.value }
    }

    fun apply() {
        val mode = _picked.value ?: return
        _picked.value = null
        changes.submit(Change.SelectMode(mode))
    }

    fun startTimedRun(power: Power, duration: Duration) {
        changes.submit(Change.StartTimedRun(power, duration))
    }

    fun stopTimedRun() {
        changes.submit(Change.StopTimedRun)
    }

    fun setUpsPower(watts: Int) {
        changes.submit(Change.SetNumber(SettingId.UpsChargePower, watts))
    }

    /** [onSaved] runs only if the rule was stored and this screen is still around. */
    fun save(rule: ScheduleRule, onSaved: () -> Unit) = submitThen(Change.SaveRule(rule), onSaved)

    fun delete(slot: Int, onDeleted: () -> Unit) = submitThen(Change.DeleteRule(slot), onDeleted)

    private fun submitThen(change: Change, onSuccess: () -> Unit) {
        val outcome = changes.submit(change)
        viewModelScope.launch { if (outcome.await().isSuccess) onSuccess() }
    }
}
