package dev.magnusv.venuslocal.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.magnusv.venuslocal.core.device.capability.WifiJoinException
import dev.magnusv.venuslocal.core.device.capability.WifiJoinResult
import dev.magnusv.venuslocal.core.device.capability.WifiSetup
import dev.magnusv.venuslocal.core.device.link.LinkException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Runs one Wi-Fi join. The password lives only in the form and this call; it's never stored. */
internal class WifiJoinViewModel(private val setup: WifiSetup) : ViewModel() {
    sealed interface State {
        data object Idle : State
        data object Working : State
        data class Joined(val result: WifiJoinResult) : State
        data class Failed(val noBluetooth: Boolean) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** Forget the outcome of a previous attempt (e.g. when the picker is opened again). */
    fun reset() {
        if (_state.value != State.Working) _state.value = State.Idle
    }

    fun join(ssid: String, password: String) {
        if (_state.value == State.Working) return
        _state.value = State.Working
        viewModelScope.launch {
            _state.value = setup.join(ssid.trim(), password.ifEmpty { null }).fold(
                onSuccess = { State.Joined(it) },
                onFailure = { State.Failed(noBluetooth = (it as? WifiJoinException)?.reason == WifiJoinException.Reason.NoBluetooth || it is LinkException) },
            )
        }
    }
}
