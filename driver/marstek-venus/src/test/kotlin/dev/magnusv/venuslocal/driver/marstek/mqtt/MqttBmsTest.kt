package dev.magnusv.venuslocal.driver.marstek.mqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttBmsTest {
    // A Control 148 answer; cells 2..15 filled in between the logged first and last ones.
    private val cells = listOf(3389) + (2..15).map { 3380 + it } + listOf(3380)
    private val payload = "cd=14,b_ver=114,b_chv=576,b_rci=0,b_rdi=1000,b_soc=100,b_soh=0,b_cap=5120,b_vol=5400,b_cur=-4," +
        "b_tem=24,b_chf=2,b_slf=0,b_cpc=512,b_err=0,b_war=0,b_ret=0,b_ent=296,b_mot=271,b_tp1=243,b_tp2=235,b_tp3=232,b_tp4=239," +
        cells.withIndex().joinToString(",") { (i, mv) -> "b_vo${i + 1}=$mv" }

    @Test fun `reads a Control 148 answer in plain units`() {
        val bms = VenusMqttReadings.bms(payload)!!
        assertEquals(54.0, bms.voltageV!!, 1e-9)
        assertEquals(-0.4, bms.currentA!!, 1e-9)
        assertEquals(57.6, bms.chargeVoltageV!!, 1e-9)
        assertEquals(100, bms.soc)
        assertEquals(5120, bms.capacityWh)
        assertEquals(24.0, bms.bmsTempC!!, 1e-9)
        assertEquals(27.1, bms.mosfetTempC!!, 1e-9)
        assertEquals(listOf(24.3, 23.5, 23.2, 23.9), bms.cellTempsC.map { Math.round(it * 10) / 10.0 })
        assertEquals(cells, bms.cellsMv)
        assertEquals(0, bms.errorCode)
        assertEquals(0, bms.warningCode)
        assertEquals("114", bms.raw["b_ver"])
    }

    @Test fun `temperature is the warmest cell sensor, else the BMS`() {
        assertEquals(24.3, VenusMqttReadings.bms(payload)!!.temperatureC!!, 1e-9)
        val noSensors = MqttBms.parse("cd=14,b_vol=5300,b_tem=21")!!
        assertTrue(noSensors.cellTempsC.isEmpty() && noSensors.cellsMv.isEmpty())
        assertEquals(21.0, noSensors.temperatureC!!, 1e-9)
    }

    @Test fun `other answers are not BMS readings`() {
        assertNull(MqttBms.parse("cd=1,cel_c=100"))
        assertNull(MqttBms.parse("b_vol=5400"))
    }
}
