package dev.magnusv.venuslocal.core.device

import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import kotlinx.coroutines.flow.StateFlow

/**
 * A connected battery as the UI sees it. Drivers implement this; screens only ever talk to this
 * interface and to [capabilities], never to protocol code.
 */
interface Device : AutoCloseable {
    val identity: DeviceIdentity

    /** Latest live data, or null until the first successful read. */
    val status: StateFlow<BatteryStatus?>

    /** Whether the everyday (network) channel currently answers. */
    val online: StateFlow<Boolean>

    /** Whether settings can be changed over Wi-Fi through the home hub (no Bluetooth needed). */
    val remoteControl: StateFlow<Boolean> get() = NotRemote

    /**
     * State of the configuration channel. Some devices only expose settings over a short-range link
     * (e.g. Bluetooth); the driver opens it on demand while a [ConfigSession] is held.
     */
    val configLink: StateFlow<ConfigLinkState>

    /**
     * What this unit can do. Can change at runtime, e.g. after a firmware update is detected, so
     * screens observe it rather than reading it once.
     */
    val capabilities: StateFlow<Capabilities>

    /**
     * Keep the configuration channel open while the returned session is held. Screens that edit
     * settings hold one for as long as they're visible. Reference counted; cheap to call.
     */
    fun openConfigSession(): ConfigSession

    /** Ask for fresh data now instead of waiting for the next poll. */
    suspend fun refresh()
}

fun interface ConfigSession : AutoCloseable

private val NotRemote: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
