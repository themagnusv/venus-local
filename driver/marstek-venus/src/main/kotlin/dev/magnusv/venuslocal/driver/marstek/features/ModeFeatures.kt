package dev.magnusv.venuslocal.driver.marstek.features

import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures.loadSchedule
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures.writeSlot
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.hm.HmRequests
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttCommands
import dev.magnusv.venuslocal.driver.marstek.spec.BluetoothCall
import dev.magnusv.venuslocal.driver.marstek.spec.Channel
import dev.magnusv.venuslocal.driver.marstek.spec.MqttCall
import dev.magnusv.venuslocal.driver.marstek.spec.feature
import dev.magnusv.venuslocal.driver.marstek.spec.from
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Work modes. On this family UPS is manual mode plus the reserved schedule slot 9 running all day at
 * full charge power; leaving UPS for another mode switches that slot off first.
 */
internal object ModeFeatures {
    val SelfConsumption = feature<Unit>("ModeSelfConsumption") {
        wifi { api.setAuto() }
        bluetooth(BLUETOOTH_MODELS) { leaveUps(); selectMode(BLE_SELF_CONSUMPTION) }
        mqtt(usable = ::mayLeaveUpsOverMqtt) { leaveUps(); selectMode(MqttCommands.SELF_CONSUMPTION) }
    }

    val Manual = feature<Unit>("ModeManual") {
        wifi { api.setManual() }
        bluetooth(BLUETOOTH_MODELS) { leaveUps(); selectMode(BLE_MANUAL) }
        mqtt(usable = ::mayLeaveUpsOverMqtt) { leaveUps(); selectMode(MqttCommands.MANUAL) }
    }

    val Ai = feature<Unit>("ModeAi") {
        wifi { api.setAi() }
        mqtt { selectMode(MqttCommands.AI) }
    }

    val Ups = feature<Unit>("ModeUps") {
        wifi(firmware = from(SYS_FIRMWARE)) { api.setUps() }
        bluetooth(MODERN_BLUETOOTH) { requireSchedule(ctx); selectMode(BLE_MANUAL); writeSlot(upsRule(ctx)) }
        mqtt { requireSchedule(ctx); selectMode(MqttCommands.MANUAL); writeSlot(upsRule(ctx)) }
    }

    /** Changing the UPS slot (its charge power) goes wherever UPS mode itself may go. */
    val UpsSlot = Ups.withActions<ScheduleRule>("ModeUps") {
        bluetooth { writeSlot(it) }
        mqtt { writeSlot(it) }
    }

    /** A timed charge (negative watts) or discharge through the Open API's passive mode. */
    data class PassiveCommand(val watts: Int, val seconds: Int)

    val Passive = feature<PassiveCommand>("ModePassive") {
        wifi(readable = false) { api.setPassive(it.watts, it.seconds) }
    }

    private const val BLE_SELF_CONSUMPTION = 0
    private const val BLE_MANUAL = 1

    private fun requireSchedule(ctx: VenusContext) {
        if (!ctx.supports(ScheduleFeatures.Schedule)) throw UnsupportedOperationException("UPS needs schedule support")
    }

    private fun upsRule(ctx: VenusContext) = ScheduleRule(
        slot = ScheduleCodec.UPS_SLOT,
        start = LocalTime.MIDNIGHT,
        end = LocalTime.of(23, 59),
        days = DayOfWeek.entries.toSet(),
        action = ScheduleAction.Charge,
        power = ctx.schedule.ups?.rule?.power?.takeIf { it.watts > 0 } ?: Power(ctx.model.maxPower),
        enabled = true,
    )

    /** Leaving UPS rewrites slot 9, so over MQTT only while UPS is off or UPS itself may go over MQTT. */
    private fun mayLeaveUpsOverMqtt(ctx: VenusContext) =
        ctx.schedule.ups?.rule?.enabled != true || ctx.has(Ups, Channel.Mqtt)

    /** Done only once a fresh reading shows the new mode, so every screen agrees right away. */
    private suspend fun BluetoothCall.selectMode(mode: Int) {
        if (!session.send(HmCommand.SET_WORK_MODE, HmRequests.workMode(mode))) {
            throw LinkException(LinkProblem.ConnectionFailed, "The battery didn't acknowledge the mode change")
        }
        check(session.awaitRuntime { it.workMode == mode }) { "The battery didn't confirm the mode change" }
    }

    private suspend fun MqttCall.selectMode(mode: Int) {
        link.write(MqttCommands.workMode(mode)) { it.workMode?.let { reported -> reported == mode } }
    }

    private suspend fun BluetoothCall.leaveUps() {
        if (!ctx.supports(ScheduleFeatures.Schedule)) return
        if (ctx.schedule.slots.value == null) loadSchedule()
        val ups = ctx.schedule.ups ?: return
        if (ups.rule.enabled) writeSlot(ups.rule.copy(enabled = false))
    }

    private suspend fun MqttCall.leaveUps() {
        val ups = ctx.schedule.ups ?: return
        if (ups.rule.enabled && ctx.supports(ScheduleFeatures.Schedule)) writeSlot(ups.rule.copy(enabled = false))
    }
}
