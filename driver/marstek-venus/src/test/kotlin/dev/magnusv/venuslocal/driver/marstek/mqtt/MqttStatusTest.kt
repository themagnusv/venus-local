package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.core.model.ScheduleAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime

class MqttStatusTest {
    private val fw148 = javaClass.getResource("/mqtt/cd1-venus-e3-fw148.txt")!!.readText()
        .lines().filter { it.isNotBlank() && !it.startsWith("#") }
    private val bypass = MqttStatus.parse(fw148[0])
    private val backup = MqttStatus.parse(fw148[1])
    private val charging = MqttStatus.parse(fw148[2])

    @Test fun `reads all fields of a Control 148 answer`() {
        assertEquals(76, bypass.raw.size)
        assertEquals("1", bypass.raw["cd"])
        assertEquals(100, bypass.soc)
        assertEquals(5120, bypass.remainingEnergyWh)
        assertEquals(8420L, bypass.chargedTotalWh)
        assertEquals(0L, bypass.dischargedTotalWh)
        assertEquals(1720L, bypass.chargedTodayWh)
        assertEquals(1, bypass.workMode)
        assertEquals(true, bypass.backupPower)
        assertEquals(2500, bypass.chargeLimit)
        assertEquals(800, bypass.dischargeLimit)
        assertEquals(88, bypass.depthOfDischarge)
        assertEquals(true, bypass.ledOn)
        assertEquals(true, bypass.localApiEnabled)
        assertEquals(30000, bypass.localApiPort)
        assertEquals(148, bypass.controlVersion)
        assertEquals(114, bypass.bmsVersion)
        assertEquals(117, bypass.inverterVersion)
        assertEquals("202512040647", bypass.commModuleVersion)
        assertEquals("Home", bypass.wifiName)
        assertEquals(-31, bypass.wifiRssi)
        // Not reported by the E 3.0 on 148.
        assertNull(bypass.surplusFeedIn)
        assertNull(bypass.peakShaving)
    }

    @Test fun `power signs in each state`() {
        assertEquals(6, bypass.inverterState)
        assertEquals(-21, bypass.batteryPower)
        assertEquals(0, bypass.gridPower)
        assertEquals(68, bypass.backupLoadPower)

        assertEquals(4, backup.inverterState)
        assertEquals(-123, backup.batteryPower)
        assertEquals(0, backup.gridPower)
        assertEquals(91, backup.backupLoadPower)

        assertEquals(2, charging.inverterState)
        assertEquals(1023, charging.batteryPower)
        assertEquals(-1067, charging.gridPower)
        assertEquals(101, charging.backupLoadPower)
    }

    @Test fun `schedule slots decode like Bluetooth 0x0A`() {
        assertEquals(10, bypass.slots.size)
        assertTrue(bypass.slots.take(9).all { it.empty })
        val ups = bypass.slots[9].rule
        assertEquals(LocalTime.MIDNIGHT to LocalTime.of(23, 59), ups.start to ups.end)
        assertEquals(DayOfWeek.entries.toSet(), ups.days)
        assertEquals(ScheduleAction.Charge, ups.action)
        assertEquals(2200, ups.power.watts)
        assertTrue(ups.enabled)
    }

    @Test fun `older answers without cd and with feed-in`() {
        val s = MqttStatus.parse("tot_i=44785,wor_m=1,tim_0=14|0|17|0|127|800|1,tim_1=bad,fu=0|1,peak_status=1,peak_power=600,led=0")
        assertNull(s.raw["cd"])
        assertEquals(447850L, s.chargedTotalWh)
        assertEquals(listOf(0), s.slots.map { it.index })
        assertEquals(ScheduleAction.Discharge, s.slots[0].rule.action)
        assertEquals(false, s.surplusFeedIn)
        assertEquals(true, s.peakShaving)
        assertEquals(600, s.peakShavingPower)
        assertFalse(s.ledOn!!)
    }
}

class MqttCommandsTest {
    private val status = MqttStatus.parse(
        javaClass.getResource("/mqtt/cd1-venus-e3-fw148.txt")!!.readText().lines().first { it.startsWith("cd=1,") },
    )

    @Test fun `slot payload is what worked on the battery`() {
        val rule = dev.magnusv.venuslocal.core.model.ScheduleRule(0, LocalTime.of(2, 5), LocalTime.of(3, 45),
            setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY), ScheduleAction.Charge, dev.magnusv.venuslocal.core.model.Power(500), enabled = false)
        assertEquals("cd=3,md=1,nm=0,bt=02:05,et=03:45,wk=5,vv=-500,as=0", MqttCommands.slot(rule))
        assertEquals("cd=2,md=5,nl=1", MqttCommands.workMode(MqttCommands.AI))
        assertEquals("cd=63,as=0", MqttCommands.peakShaving(false, 600))
    }

    @Test fun `status reads like a Bluetooth reading`() {
        val r = status.toRuntime()
        assertEquals(88, r.depthOfDischarge)
        assertEquals(2500, r.chargeLimit)
        assertEquals(true, r.ledOn)
        assertNull(r.bluetoothEnabled)
        val slots = dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec.decode(status.schedulePayload()!!)
        assertEquals(status.slots.map { it.rule }, slots.map { it.rule })
        assertEquals(-2200, dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec.rawPower(slots[9].rule))
    }
}

class VenusMqttReadingsTest {
    private val lines = javaClass.getResource("/mqtt/cd1-venus-e3-fw148.txt")!!.readText().lines().filter { it.startsWith("cd=1,") }

    @Test fun `hub readings from the MQTT status`() {
        val at = java.time.Instant.parse("2026-11-21T16:52:43Z")
        val charging = VenusMqttReadings.status(lines[2], "Venus E 3.0", at)!!
        assertEquals(94, charging.stateOfCharge)
        assertEquals(1023, charging.batteryPower?.watts)
        assertEquals(-1067, charging.gridPower?.watts)
        assertEquals(101, charging.backupPower?.watts)
        assertEquals(dev.magnusv.venuslocal.core.model.BatteryActivity.Charging, charging.activity)
        assertEquals(dev.magnusv.venuslocal.core.model.WorkMode.Ups, charging.workMode)
        assertEquals(8440L, charging.energy?.chargedTotal?.wattHours)
        assertEquals(at, charging.timestamp)
        assertEquals(dev.magnusv.venuslocal.core.model.BatteryActivity.Bypass, VenusMqttReadings.status(lines[0], null, at)!!.activity)
        assertEquals(-31, VenusMqttReadings.wifiRssi(lines[0]))
    }
}
