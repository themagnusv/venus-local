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

/**
 * Moves the app to the address two servers share, once the configured server names one and it answers
 * with the same password. A name or an https address was chosen on purpose and stays.
 */
suspend fun HubConnection.useSharedAddress() {
    val current = settings.value ?: return
    val url = HubClient(current.address).baseUrl
    val (host, port) = OWN_ADDRESS.matchEntire(url)?.destructured ?: return
    try {
        val shared = HubClient(current.address, current.token).server().sharedAddress ?: return
        if (shared == host) return
        val moved = current.copy(address = shared + port)
        if (HubClient(moved.address, moved.token).server().sharedAddress == shared && settings.value == current) save(moved)
    } catch (_: HubException) {
        // Not reachable now, or an older server: looked at again the next time the app opens.
    }
}

private val OWN_ADDRESS = Regex("""http://(\d{1,3}(?:\.\d{1,3}){3})(:\d+)?""")
