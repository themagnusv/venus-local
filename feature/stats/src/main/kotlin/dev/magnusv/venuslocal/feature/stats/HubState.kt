package dev.magnusv.venuslocal.feature.stats

/** What a hub-backed screen shows. */
internal sealed interface HubState<out T> {
    data object NotConfigured : HubState<Nothing>
    data object Loading : HubState<Nothing>
    data class Failed(val message: String?) : HubState<Nothing>
    data class Ready<T>(val data: T) : HubState<T>
}
