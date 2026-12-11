package dev.magnusv.venuslocal.core.hubapi

import kotlinx.coroutines.flow.StateFlow

/** Where the home hub is. [token] only if the hub requires one. */
data class HubSettings(val address: String, val token: String? = null)

/** The app's configured home hub; null settings = none configured. */
interface HubConnection {
    val settings: StateFlow<HubSettings?>

    suspend fun save(settings: HubSettings?)
}

/** A client for the configured hub, or null when none is set up. */
fun HubConnection.client(): HubClient? = settings.value?.let { HubClient(it.address, it.token) }
