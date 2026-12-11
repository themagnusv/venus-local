package dev.magnusv.venuslocal.feature.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.magnusv.venuslocal.core.hubapi.EnergyDto
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.SamplePointDto
import dev.magnusv.venuslocal.core.hubapi.StatsPeriod
import dev.magnusv.venuslocal.core.hubapi.client
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

internal data class StatsData(val energy: EnergyDto, val charge: List<SamplePointDto>?)

internal class StatisticsViewModel(private val hub: HubConnection, private val deviceId: String) : ViewModel() {
    private val _period = MutableStateFlow(StatsPeriod.Day)
    val period: StateFlow<StatsPeriod> = _period.asStateFlow()

    private val _date = MutableStateFlow(LocalDate.now())
    val date: StateFlow<LocalDate> = _date.asStateFlow()

    private val _state = MutableStateFlow<HubState<StatsData>>(HubState.Loading)
    val state: StateFlow<HubState<StatsData>> = _state.asStateFlow()

    private var loading: Job? = null

    init {
        viewModelScope.launch { hub.settings.collect { load() } }
    }

    fun select(period: StatsPeriod) {
        _period.value = period
        _date.value = LocalDate.now()
        load()
    }

    fun step(steps: Long) {
        val next = _period.value.shift(_date.value, steps)
        if (next.isAfter(LocalDate.now())) return
        _date.value = next
        load()
    }

    fun load() {
        val client = hub.client() ?: run { _state.value = HubState.NotConfigured; return }
        val period = _period.value
        val date = _date.value
        loading?.cancel()
        loading = viewModelScope.launch {
            _state.value = HubState.Loading
            _state.value = runCatching {
                val energy = client.energy(deviceId, period, date)
                // The charge curve only makes sense for a single day.
                val charge = if (period == StatsPeriod.Day) {
                    val zone = ZoneId.systemDefault()
                    client.samples(deviceId, date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant(), points = 288)
                } else null
                StatsData(energy, charge)
            }.fold({ HubState.Ready(it) }, { HubState.Failed(it.message) })
        }
    }
}
