package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.capability.PassiveControl
import dev.magnusv.venuslocal.core.device.capability.PassiveRun
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.features.ModeFeatures
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration

/**
 * Timed charge/discharge through the Wi-Fi API's passive mode.
 *
 * When the countdown ends the battery stays in passive mode at 0 W instead of returning to its
 * previous mode (verified on fw 148), so this class remembers that mode and switches back itself.
 * The run is persisted, so an app restart after the end time still restores it.
 */
internal class VenusPassive(
    private val ctx: VenusContext,
    private val status: StateFlow<BatteryStatus?>,
    private val modes: () -> WorkModeControl?,
    private val persisted: Persisted,
) : PassiveControl {
    interface Persisted {
        fun load(): String?
        fun save(value: String?)
    }

    override val maxCharge: StateFlow<Power> = ctx.runtime
        .map { cap(it?.chargeLimit) }
        .stateIn(ctx.scope, SharingStarted.Eagerly, cap(null))

    override val maxDischarge: StateFlow<Power> = ctx.runtime
        .map { cap(it?.dischargeLimit) }
        .stateIn(ctx.scope, SharingStarted.Eagerly, cap(null))

    private val _active = MutableStateFlow(persisted.load()?.let(::decode))
    override val active: StateFlow<PassiveRun?> = _active.asStateFlow()

    init {
        ctx.scope.launch { supervise() }
    }

    override suspend fun run(power: Power, duration: Duration): Result<Unit> = runCatching {
        val limit = if (power.watts < 0) maxCharge.value else maxDischarge.value
        require(power.abs <= limit) { "Power must be within ${limit.watts} W" }
        val seconds = duration.inWholeSeconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
        // Starting again during a run keeps the original mode to return to.
        val restoreTo = _active.value?.restoreTo ?: status.value?.workMode?.takeIf { it != WorkMode.Passive }
        ctx.perform(ModeFeatures.Passive, ModeFeatures.PassiveCommand(power.watts, seconds))
        val now = System.currentTimeMillis()
        remember(PassiveRun(power, startedAt = now, endsAt = now + seconds * 1000L, restoreTo = restoreTo))
    }

    override suspend fun stop(): Result<Unit> = runCatching {
        val run = _active.value ?: return@runCatching
        restore(run)
    }

    /** Ends the run at its end time, and forgets it if the user picks another mode meanwhile. */
    private suspend fun supervise() {
        _active.collectLatest { run ->
            if (run == null) return@collectLatest
            ctx.scope.launch { watch(run) }.also { watcher ->
                try {
                    delay(run.endsAt - System.currentTimeMillis())
                    while (_active.value == run) {
                        if (runCatching { restore(run) }.isSuccess) break
                        delay(RETRY_MILLIS)
                    }
                } finally {
                    watcher.cancel()
                }
            }
        }
    }

    /**
     * Forgets the run if the user picks another mode meanwhile. Also re-sends it when the battery
     * stays in passive mode but stops moving power: changing meter settings mid-run does that
     * (seen on fw 148), and the battery doesn't report it.
     */
    private suspend fun watch(run: PassiveRun) {
        var stalledSince: Long? = null
        var lastResend = run.startedAt
        status.collect { s ->
            val now = System.currentTimeMillis()
            if (now - run.startedAt < GRACE_MILLIS || s == null || _active.value != run) return@collect
            when (s.workMode) {
                null -> Unit
                WorkMode.Passive -> {
                    val moving = s.gridPower?.let { it.abs.watts >= run.power.abs.watts / 4 } ?: true
                    stalledSince = if (moving) null else stalledSince ?: now
                    val remaining = run.endsAt - now
                    val since = stalledSince
                    if (since != null && now - since > STALL_MILLIS && now - lastResend > STALL_MILLIS && remaining > STALL_MILLIS) {
                        lastResend = now
                        stalledSince = null
                        runCatching {
                            ctx.perform(ModeFeatures.Passive, ModeFeatures.PassiveCommand(run.power.watts, (remaining / 1000).toInt()))
                        }
                    }
                }
                else -> remember(null)
            }
        }
    }

    private suspend fun restore(run: PassiveRun) {
        val mode = run.restoreTo
        val control = modes()
        if (mode != null && control != null) control.select(mode).getOrThrow()
        else ctx.perform(ModeFeatures.Passive, ModeFeatures.PassiveCommand(0, 1))
        if (_active.value == run) remember(null)
    }

    private fun remember(run: PassiveRun?) {
        _active.value = run
        persisted.save(run?.let(::encode))
    }

    private fun cap(limit: Int?): Power =
        Power((limit?.takeIf { it > 0 } ?: ctx.model.maxPower).coerceAtMost(ctx.model.maxPower))

    private fun encode(run: PassiveRun) = listOf(run.power.watts, run.startedAt, run.endsAt, run.restoreTo?.name ?: "").joinToString(",")

    private fun decode(raw: String): PassiveRun? = runCatching {
        val (power, started, ends, mode) = raw.split(",")
        PassiveRun(Power(power.toInt()), started.toLong(), ends.toLong(), mode.takeIf { it.isNotEmpty() }?.let(WorkMode::valueOf))
    }.getOrNull()

    private companion object {
        /** Status lags a write by a poll or two; don't read the old mode as "user changed it". */
        const val GRACE_MILLIS = 30_000L
        const val RETRY_MILLIS = 30_000L
        const val STALL_MILLIS = 60_000L
    }
}
