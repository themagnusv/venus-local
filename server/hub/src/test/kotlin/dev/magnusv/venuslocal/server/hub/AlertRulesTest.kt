package dev.magnusv.venuslocal.server.hub

import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.hub.alerts.AlertRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AlertRulesTest {
    private val t0 = Instant.parse("2026-11-14T12:00:00Z")
    private fun rules() = AlertRules(HubConfig.AlertSettings(lowBatteryPercent = 20, offlineMinutes = 10))

    @Test
    fun lowBatteryFiresOnceAndRecoversWithHysteresis() {
        val r = rules()
        assertTrue(r.onReading("b", "Battery", 25, t0).isEmpty())
        assertEquals(listOf(AlertKind.LowBattery), r.onReading("b", "Battery", 20, t0).map { it.kind })
        assertTrue(r.onReading("b", "Battery", 18, t0).isEmpty())
        // 21-24 % is still inside the hysteresis band.
        assertTrue(r.onReading("b", "Battery", 24, t0).isEmpty())
        assertEquals(listOf(AlertKind.BatteryRecovered), r.onReading("b", "Battery", 25, t0).map { it.kind })
    }

    @Test
    fun offlineAfterSilenceThenBackOnline() {
        val r = rules()
        r.onReading("b", "Battery", 50, t0)
        assertTrue(r.onTick("b", "Battery", t0.plusSeconds(9 * 60)).isEmpty())
        assertEquals(listOf(AlertKind.Offline), r.onTick("b", "Battery", t0.plusSeconds(10 * 60)).map { it.kind })
        assertTrue(r.onTick("b", "Battery", t0.plusSeconds(30 * 60)).isEmpty())
        assertEquals(listOf(AlertKind.BackOnline), r.onReading("b", "Battery", 50, t0.plusSeconds(31 * 60)).map { it.kind })
    }

    @Test
    fun neverReadBatteryCountsFromFirstTick() {
        val r = rules()
        assertTrue(r.onTick("b", "Battery", t0).isEmpty())
        assertEquals(listOf(AlertKind.Offline), r.onTick("b", "Battery", t0.plusSeconds(10 * 60)).map { it.kind })
    }

    @Test
    fun zeroThresholdDisablesLowBattery() {
        val r = AlertRules(HubConfig.AlertSettings(lowBatteryPercent = 0, offlineMinutes = 10))
        assertTrue(r.onReading("b", "Battery", 0, t0).isEmpty())
    }

    @Test
    fun parsesBatteryList() {
        assertEquals(
            listOf(HubConfig.BatteryAddress("192.168.0.111", null), HubConfig.BatteryAddress("10.0.0.5", 30001)),
            HubConfig.parseBatteries(" 192.168.0.111, 10.0.0.5:30001 "),
        )
    }

    @Test
    fun subnetAroundBatteryOrConfigured() {
        assertEquals(HubConfig.Subnet("192.168.0.0", 24), HubConfig.BatteryAddress("192.168.0.111", null).subnet(null))
        assertEquals(HubConfig.Subnet("10.0.0.64", 26), HubConfig.Subnet.parse("10.0.0.77/26"))
        val configured = HubConfig.Subnet.parse("192.168.2.0/24")
        assertEquals(configured, HubConfig.BatteryAddress("192.168.0.111", null).subnet(configured))
        // Too large to sweep quickly, or not an address at all.
        assertEquals(null, HubConfig.Subnet.parse("10.0.0.0/16"))
        assertEquals(null, HubConfig.BatteryAddress("battery.lan", null).subnet(null))
    }

    @Test fun `active conditions are what's wrong right now`() {
        val r = AlertRules(HubConfig.AlertSettings(lowBatteryPercent = 20, offlineMinutes = 10))
        val t = java.time.Instant.parse("2026-11-30T00:00:00Z")
        r.onReading("a", "A", 15, t)
        r.onTick("b", "B", t)
        r.onTick("b", "B", t.plusSeconds(700))
        assertEquals(listOf(AlertKind.LowBattery, AlertKind.Offline), r.active().map { it.kind })
        r.onReading("a", "A", 30, t.plusSeconds(800))
        r.onReading("b", "B", 50, t.plusSeconds(800))
        assertEquals(emptyList<AlertKind>(), r.active().map { it.kind })
    }

    @Test
    fun gridOutageLastsThroughTheReserveAndEndsWhenTheGridStaysBack() {
        val r = rules()
        val at = { minutes: Long -> t0.plusSeconds(minutes * 60) }
        assertTrue(r.onReading("b", "Garage", 100, at(0), BatteryActivity.Bypass).isEmpty())
        val lost = r.onReading("b", "Garage", 100, at(1), BatteryActivity.Backup)
        assertEquals(listOf(AlertKind.GridLost), lost.map { it.kind })
        assertEquals(mapOf("name" to "Garage"), lost.single().params)
        assertEquals(listOf(AlertKind.GridLost), r.active().map { it.kind })
        // At the reserve the battery stops supplying, but the grid is still gone.
        assertTrue(r.onReading("b", "Garage", 30, at(160), BatteryActivity.Standby).isEmpty())
        assertTrue(r.onTick("b", "Garage", at(165)).isEmpty())
        // A flicker of charging isn't the grid's return.
        r.onReading("b", "Garage", 30, at(200), BatteryActivity.Charging)
        r.onReading("b", "Garage", 30, at(201), BatteryActivity.Backup)
        assertTrue(r.onTick("b", "Garage", at(205)).isEmpty())
        // Charging that lasts is: dated to its first reading.
        r.onReading("b", "Garage", 31, at(210), BatteryActivity.Charging)
        r.onReading("b", "Garage", 32, at(211), BatteryActivity.Charging)
        val back = r.onTick("b", "Garage", at(212))
        assertEquals(listOf(AlertKind.GridBack), back.map { it.kind })
        assertEquals(at(210), back.single().at)
        assertTrue(r.active().none { it.kind == AlertKind.GridLost })
    }

    @Test
    fun anOutageOpenAtARestartIsNeitherRepeatedNorLost() {
        val r = rules()
        r.seedGrid("b", "Garage", t0)
        assertTrue(r.onReading("b", "Garage", 80, t0.plusSeconds(60), BatteryActivity.Backup).none { it.kind == AlertKind.GridLost })
        r.onReading("b", "Garage", 80, t0.plusSeconds(120), BatteryActivity.Charging)
        assertEquals(listOf(AlertKind.GridBack), r.onTick("b", "Garage", t0.plusSeconds(300)).map { it.kind })
    }
}
