package dev.magnusv.venuslocal.driver.marstek.hm

import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Manual-mode slots. Read layout (0x0A): 10 × 8 bytes. Write layout (0x09): 10 bytes with a leading
 * selector and slot index. Power sign encodes the action. docs/ble-protocol.md §3.3–3.4.
 */
internal object ScheduleCodec {
    const val SLOT_COUNT = 10
    const val UPS_SLOT = 9
    private const val SELF_CONSUMPTION_RAW = -1

    /** A decoded slot, including the UPS slot which isn't a user rule. */
    data class Slot(val index: Int, val rule: ScheduleRule, val empty: Boolean)

    fun decode(payload: ByteArray): List<Slot> {
        val r = ByteReader(payload)
        return (0 until SLOT_COUNT).mapNotNull { i ->
            val o = i * 8
            if (o + 8 > payload.size) return@mapNotNull null
            slot(i, r.u8(o)!!, r.u8(o + 1)!!, r.u8(o + 2)!!, r.u8(o + 3)!!, r.u8(o + 4)!!, r.i16(o + 5)!!, r.bool(o + 7)!!)
        }
    }

    /** One slot from its raw fields; the same fields come over MQTT as `tim_<n>=sh|sm|eh|em|days|power|enabled`. */
    fun slot(index: Int, sh: Int, sm: Int, eh: Int, em: Int, dayMask: Int, raw: Int, enabled: Boolean): Slot {
        val action = when {
            index == UPS_SLOT || raw < 0 && raw != SELF_CONSUMPTION_RAW -> ScheduleAction.Charge
            raw == SELF_CONSUMPTION_RAW -> ScheduleAction.SelfConsumption
            else -> ScheduleAction.Discharge
        }
        val power = if (action == ScheduleAction.SelfConsumption) 0 else kotlin.math.abs(raw)
        return Slot(
            index = index,
            rule = ScheduleRule(
                slot = index,
                start = time(sh, sm),
                end = time(eh, em),
                days = daysOf(dayMask),
                action = action,
                power = Power(power),
                enabled = enabled,
            ),
            empty = sh == 0 && sm == 0 && eh == 0 && em == 0 && !enabled,
        )
    }

    /** The power field as stored: negative charges, positive discharges, -1 = self-consumption. */
    fun rawPower(rule: ScheduleRule): Int = when (rule.action) {
        ScheduleAction.Charge -> -rule.power.watts
        ScheduleAction.Discharge -> rule.power.watts
        ScheduleAction.SelfConsumption -> SELF_CONSUMPTION_RAW
    }

    fun encode(rule: ScheduleRule): ByteArray {
        val raw = rawPower(rule)
        return byteArrayOf(
            0x01,
            rule.slot.toByte(),
            rule.start.hour.toByte(), rule.start.minute.toByte(),
            rule.end.hour.toByte(), rule.end.minute.toByte(),
            maskOf(rule.days).toByte(),
        ) + le16(raw) + byteArrayOf(if (rule.enabled) 1 else 0)
    }

    /** Writing an all-zero, disabled slot is how the device stores "no rule here". */
    fun cleared(slot: Int) = ScheduleRule(
        slot = slot,
        start = LocalTime.MIDNIGHT,
        end = LocalTime.MIDNIGHT,
        days = emptySet(),
        action = ScheduleAction.Charge,
        power = Power.Zero,
        enabled = false,
    )

    /** Bit 0 = Monday … bit 6 = Sunday (same mask as the Wi-Fi API's week_set). */
    fun maskOf(days: Set<DayOfWeek>): Int = days.fold(0) { acc, d -> acc or (1 shl (d.value - 1)) }

    fun daysOf(mask: Int): Set<DayOfWeek> = DayOfWeek.entries.filter { mask and (1 shl (it.value - 1)) != 0 }.toSet()

    private fun time(h: Int, m: Int): LocalTime =
        if (h in 0..23 && m in 0..59) LocalTime.of(h, m) else LocalTime.of(23, 59)
}
