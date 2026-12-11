package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingUnit
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.features.ModeFeatures
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures.loadSchedule
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures.writeSlot
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import dev.magnusv.venuslocal.driver.marstek.spec.BluetoothCall
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Charging power used in UPS mode; stored as the power of reserved schedule slot 9. */
internal class VenusUpsPower(private val ctx: VenusContext) : NumberSetting {
    override val id = SettingId.UpsChargePower
    override val range = 100..ctx.model.maxPower
    override val step = 50
    override val unit = SettingUnit.Watts
    override val readable = true

    override val value: StateFlow<Int?> = ctx.schedule.slots
        .map { it?.firstOrNull { s -> s.index == ScheduleCodec.UPS_SLOT }?.rule?.power?.watts?.takeIf { w -> w > 0 } }
        .stateIn(ctx.scope, SharingStarted.Eagerly, null)

    override suspend fun set(value: Int): Result<Unit> = runCatching {
        require(value in range) { "$value is outside $range" }
        val known = ctx.schedule.ups
        if (known != null) {
            ctx.perform(ModeFeatures.UpsSlot, known.rule.copy(power = Power(value)))
        } else {
            // Nothing read yet: read the slots over Bluetooth first.
            ctx.bluetooth!!.withSession { session ->
                val call = BluetoothCall(ctx, session)
                call.loadSchedule()
                val ups = ctx.schedule.ups ?: error("UPS slot unavailable")
                call.writeSlot(ups.rule.copy(power = Power(value)))
            }
        }
    }
}
