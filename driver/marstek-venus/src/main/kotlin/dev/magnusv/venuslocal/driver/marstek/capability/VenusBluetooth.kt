package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import dev.magnusv.venuslocal.core.device.setting.SettingQueuedException
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Bluetooth on/off.
 *
 * Turning it off over Bluetooth cuts the link the command travels on, so "off" has no read-back.
 * Turning it back on needs a channel to the battery: the Wi-Fi command exists from firmware 150; on
 * older firmware Bluetooth is only reachable for about 10 minutes after the battery restarts. So a
 * failed "on" is remembered ([BluetoothRestore]) and retried until it lands.
 */
internal class VenusBluetoothToggle(
    private val core: SettingCore<Boolean>,
    private val restore: BluetoothRestore,
    /** Listens for the battery's advertisements; see [BluetoothSessions.advertising]. */
    private val advertising: (suspend () -> Boolean?)? = null,
    scope: CoroutineScope? = null,
) : ToggleSetting {
    override val id get() = core.id
    override val title get() = core.title
    override val value get() = core.value
    override val readable get() = core.readable

    init {
        restore.attach { core.set(true) }
        // Over Wi-Fi nothing reports whether Bluetooth is on, so without a Bluetooth reading the
        // switch would stay blank and unusable. Listening for a few seconds settles it.
        val probe = advertising
        if (probe != null && scope != null) scope.launch {
            if (core.value.value == null) probe()?.let { heard -> if (core.value.value == null) core.learn(heard) }
        }
    }

    override suspend fun set(value: Boolean): Result<Unit> {
        restore.cancel()
        val result = core.set(value)
        val error = result.exceptionOrNull()
        if (value && error is LinkException && error.problem !in USER_FIXABLE) {
            restore.request()
            return Result.failure(SettingQueuedException(id))
        }
        return result
    }

    private companion object {
        val USER_FIXABLE = setOf(LinkProblem.PermissionMissing, LinkProblem.RadioOff)
    }
}

/**
 * A pending "turn Bluetooth back on", kept across app restarts and retried while the app is open.
 * One per device, so rebuilt capabilities don't start a second retry loop.
 */
internal class BluetoothRestore(
    scope: CoroutineScope,
    foreground: StateFlow<Boolean>,
    private val persisted: Persisted,
    private val log: (String) -> Unit,
) {
    interface Persisted {
        fun load(): Boolean
        fun save(pending: Boolean)
    }

    private val _pending = MutableStateFlow(persisted.load())
    val pending: StateFlow<Boolean> = _pending

    @Volatile private var apply: (suspend () -> Result<Unit>)? = null

    init {
        scope.launch {
            combine(_pending, foreground) { pending, open -> pending && open }
                .distinctUntilChanged()
                .collectLatest { active ->
                    if (!active) return@collectLatest
                    while (true) {
                        delay(RETRY_MILLIS)
                        val attempt = apply ?: continue
                        if (attempt().isSuccess) {
                            log("Bluetooth is back on")
                            remember(false)
                            return@collectLatest
                        }
                    }
                }
        }
    }

    fun attach(block: suspend () -> Result<Unit>) {
        apply = block
    }

    fun request() = remember(true)

    fun cancel() = remember(false)

    private fun remember(pending: Boolean) {
        _pending.value = pending
        persisted.save(pending)
    }

    private companion object {
        /** Each try scans for up to 10 s; the window after a restart is about 10 minutes. */
        const val RETRY_MILLIS = 20_000L
    }
}
