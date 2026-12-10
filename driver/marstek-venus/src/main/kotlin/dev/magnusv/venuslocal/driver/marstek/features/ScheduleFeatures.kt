package dev.magnusv.venuslocal.driver.marstek.features

import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttCommands
import dev.magnusv.venuslocal.driver.marstek.spec.BluetoothCall
import dev.magnusv.venuslocal.driver.marstek.spec.MqttCall
import dev.magnusv.venuslocal.driver.marstek.spec.feature
import kotlinx.coroutines.delay

/**
 * Manual-mode rules, stored in device slots 0..8 (slot 9 is reserved for UPS). The Open API can write
 * slots but not list them; MQTT lists them in the status.
 */
internal object ScheduleFeatures {
    val Schedule = feature<ScheduleRule>("Schedule") {
        bluetooth(BLUETOOTH_MODELS) { writeSlot(it) }
        mqtt { writeSlot(it) }
    }

    private const val SETTLE_MILLIS = 1_500L

    /**
     * Writes one slot once and confirms it by reading the schedule back. Never resent: an unconfirmed
     * slot write is reported, and a repeated one preceded a battery lockup (docs/ble-protocol.md §8).
     */
    suspend fun BluetoothCall.writeSlot(rule: ScheduleRule) {
        val encoded = ScheduleCodec.encode(rule)
        session.send(HmCommand.SET_WORK_MODE, encoded)
        delay(SETTLE_MILLIS)
        loadSchedule()
        val stored = ctx.schedule.slots.value?.firstOrNull { it.index == rule.slot }
        check(stored != null && ScheduleCodec.encode(stored.rule).contentEquals(encoded)) {
            "The battery didn't store schedule slot ${rule.slot}"
        }
    }

    /** Same as over Bluetooth: sent once, confirmed by the slot in the status read right after. */
    suspend fun MqttCall.writeSlot(rule: ScheduleRule) {
        val encoded = ScheduleCodec.encode(rule)
        link.write(MqttCommands.slot(rule)) { status ->
            status.slots.firstOrNull { it.index == rule.slot }?.let { ScheduleCodec.encode(it.rule).contentEquals(encoded) }
        }
        link.reading.value?.let { (status, at) -> status.schedulePayload()?.let { ctx.schedule.update(it, at) } }
    }

    /** Reads all ten slots into the schedule store. */
    suspend fun BluetoothCall.loadSchedule() {
        ctx.schedule.update(session.request(HmCommand.GET_WORK_MODE_SETTINGS, byteArrayOf(0x01)))
    }
}
