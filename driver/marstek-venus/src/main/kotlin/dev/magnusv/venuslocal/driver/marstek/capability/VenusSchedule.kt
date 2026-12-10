package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleLimits
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures.loadSchedule
import dev.magnusv.venuslocal.driver.marstek.ble.HmSession
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import dev.magnusv.venuslocal.driver.marstek.spec.BluetoothCall
import dev.magnusv.venuslocal.driver.marstek.spec.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Manual-mode rules, stored in device slots 0..8 (slot 9 is reserved for UPS). Slots are listed and
 * written over Bluetooth, or over MQTT through the home hub (the status carries every slot).
 */
internal class VenusSchedule(private val ctx: VenusContext) : ScheduleControl {
    override val rules: StateFlow<List<ScheduleRule>?> = ctx.schedule.slots
        .map { slots -> slots?.filter { it.index != ScheduleCodec.UPS_SLOT && !it.empty }?.map { it.rule } }
        .stateIn(ctx.scope, SharingStarted.Eagerly, null)

    /** Rule power can't exceed what the battery is currently allowed to charge or deliver. */
    override val limits: StateFlow<ScheduleLimits> = ctx.latest
        .map { r ->
            fun cap(limit: Int?) = MIN_POWER..(limit?.takeIf { it >= MIN_POWER } ?: ctx.model.maxPower).coerceAtMost(ctx.model.maxPower)
            ScheduleLimits(
                maxRules = ScheduleCodec.UPS_SLOT,
                chargePower = cap(r?.chargeLimit),
                dischargePower = cap(r?.dischargeLimit),
                powerStep = 50,
                actions = ScheduleAction.entries.toSet(),
                allowsOvernight = false,
            )
        }
        .stateIn(ctx.scope, SharingStarted.Eagerly, defaultLimits())

    private fun defaultLimits() = ScheduleLimits(
        maxRules = ScheduleCodec.UPS_SLOT,
        chargePower = MIN_POWER..ctx.model.maxPower,
        dischargePower = MIN_POWER..ctx.model.maxPower,
        powerStep = 50,
        actions = ScheduleAction.entries.toSet(),
        allowsOvernight = false,
    )

    override suspend fun reload(): Result<Unit> = runCatching {
        val live = ctx.bluetooth?.session?.value
        val link = ctx.mqtt
        when {
            live != null -> BluetoothCall(ctx, live).loadSchedule()
            // The device keeps the store in line with every MQTT status.
            link != null && ctx.has(ScheduleFeatures.Schedule, Channel.Mqtt) && link.online.value -> link.refresh()
            else -> bluetooth { BluetoothCall(ctx, it).loadSchedule() }
        }
    }

    override suspend fun save(rule: ScheduleRule): Result<Unit> = runCatching {
        require(rule.slot in 0 until ScheduleCodec.UPS_SLOT) { "Slot ${rule.slot} is not a rule slot" }
        if (rule.action != ScheduleAction.SelfConsumption) {
            val range = limits.value.powerRange(rule.action)
            require(rule.power.watts in range) { "Power must be within $range" }
        }
        require(rule.end > rule.start) { "The end time must be after the start time" }
        ctx.perform(ScheduleFeatures.Schedule, rule)
    }

    override suspend fun delete(slot: Int): Result<Unit> = runCatching {
        ctx.perform(ScheduleFeatures.Schedule, ScheduleCodec.cleared(slot))
    }

    override fun freeSlot(): Int? {
        val used = rules.value.orEmpty().map { it.slot }.toSet()
        return (0 until ScheduleCodec.UPS_SLOT).firstOrNull { it !in used }
    }

    private suspend fun <T> bluetooth(block: suspend (HmSession) -> T): T =
        (ctx.bluetooth ?: throw UnsupportedOperationException("Schedules need Bluetooth")).withSession(block)

    private companion object {
        const val MIN_POWER = 100
    }
}
