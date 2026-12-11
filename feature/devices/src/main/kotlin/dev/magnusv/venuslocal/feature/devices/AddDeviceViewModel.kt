package dev.magnusv.venuslocal.feature.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class AddDeviceViewModel(private val directory: DeviceDirectory) : ViewModel() {

    data class State(
        val searching: Boolean = false,
        val found: List<DeviceIdentity> = emptyList(),
        val probing: Boolean = false,
        val probeFailed: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var search: Job? = null

    fun startSearch() {
        search?.cancel()
        _state.update { it.copy(searching = true) }
        search = viewModelScope.launch {
            try {
                directory.discover().collect { identity -> addFound(identity) }
            } catch (_: Exception) {
                // Discovery is best effort; manual entry remains available.
            } finally {
                _state.update { it.copy(searching = false) }
            }
        }
    }

    fun probe(host: String, onFound: (DeviceIdentity) -> Unit) {
        if (host.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(probing = true, probeFailed = false) }
            val identity = directory.probe(host.trim())
            _state.update { it.copy(probing = false, probeFailed = identity == null) }
            identity?.let { addFound(it); onFound(it) }
        }
    }

    fun add(identity: DeviceIdentity, onAdded: (String) -> Unit) {
        viewModelScope.launch {
            directory.save(identity)
            onAdded(identity.id)
        }
    }

    /** A unit found over Wi-Fi replaces a Bluetooth-only sighting of the same hardware. */
    private fun addFound(identity: DeviceIdentity) = _state.update { s ->
        val existing = s.found.firstOrNull { it.id == identity.id }
        val keep = existing == null || (existing.addresses.host == null && identity.addresses.host != null)
        if (!keep) s else s.copy(found = s.found.filterNot { it.id == identity.id } + identity)
    }
}
