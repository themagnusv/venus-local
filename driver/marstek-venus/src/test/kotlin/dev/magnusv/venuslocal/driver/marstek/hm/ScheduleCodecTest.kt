package dev.magnusv.venuslocal.driver.marstek.hm

import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class ScheduleCodecTest {
    @Test fun `encodes the vendor capture example`() {
        // Slot 0, 13:00-16:00, Thursday, charge 2000 W, disabled.
        val rule = ScheduleRule(0, LocalTime.of(13, 0), LocalTime.of(16, 0), setOf(DayOfWeek.THURSDAY),
            ScheduleAction.Charge, Power(2000), enabled = false)
        val frame = HmFrame(0x09, ScheduleCodec.encode(rule)).encode()
        val expected = "73 0F 23 09 01 00 0D 00 10 00 08 30 F8 00 8A".split(' ').map { it.toInt(16).toByte() }
        assertArrayEquals(expected.toByteArray(), frame)
    }

    @Test fun `decodes actions from power sign`() {
        fun slot(raw: Int, enabled: Int = 1) = byteArrayOf(1, 0, 2, 0, 0x7F) + le16(raw) + byteArrayOf(enabled.toByte())
        val payload = slot(-800) + slot(600) + slot(-1) + ByteArray(8 * 6) + slot(-1000)
        val slots = ScheduleCodec.decode(payload)
        assertEquals(10, slots.size)
        assertEquals(ScheduleAction.Charge to 800, slots[0].rule.action to slots[0].rule.power.watts)
        assertEquals(ScheduleAction.Discharge to 600, slots[1].rule.action to slots[1].rule.power.watts)
        assertEquals(ScheduleAction.SelfConsumption, slots[2].rule.action)
        assertTrue(slots[3].empty)
        assertEquals(DayOfWeek.entries.toSet(), slots[0].rule.days)
        assertEquals(1000, slots[9].rule.power.watts)
    }

    @Test fun `day mask matches wifi week_set`() {
        assertEquals(1, ScheduleCodec.maskOf(setOf(DayOfWeek.MONDAY)))
        assertEquals(3, ScheduleCodec.maskOf(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY)))
        assertEquals(0x7F, ScheduleCodec.maskOf(DayOfWeek.entries.toSet()))
    }
}
