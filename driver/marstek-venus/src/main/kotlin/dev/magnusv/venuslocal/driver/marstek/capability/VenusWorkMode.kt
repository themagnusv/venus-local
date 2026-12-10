package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.features.ModeFeatures
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Work modes as [ModeFeatures] defines them for this unit. */
internal class VenusWorkMode(private val ctx: VenusContext, status: StateFlow<BatteryStatus?>) : WorkModeControl {
    private val features = listOf(
        WorkMode.SelfConsumption to ModeFeatures.SelfConsumption,
        WorkMode.AiOptimization to ModeFeatures.Ai,
        WorkMode.Manual to ModeFeatures.Manual,
        WorkMode.Ups to ModeFeatures.Ups,
    )

    override val supported: List<WorkMode> = features.filter { (_, feature) -> ctx.supports(feature) }.map { it.first }

    override val current: StateFlow<WorkMode?> =
        status.map { it?.workMode }.stateIn(ctx.scope, SharingStarted.Eagerly, null)

    override suspend fun select(mode: WorkMode): Result<Unit> = runCatching {
        val feature = features.firstOrNull { it.first == mode }?.second
            ?: throw IllegalArgumentException("Use PassiveControl to start passive mode")
        ctx.perform(feature, Unit)
    }
}
