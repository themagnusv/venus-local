package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.openapi.BatteryDto
import dev.magnusv.venuslocal.driver.marstek.openapi.EsModeDto
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusMapperTest {
    private val bluetooth = RuntimeInfo.parse(ByteArray(STATE_PAYLOAD), VenusModel.VenusE3).copy(soc = 80)
    private val wifiSaysAuto = WifiSnapshot(mode = EsModeDto(mode = "Auto", soc = 80))

    @Test
    fun `a newer Bluetooth reading decides the mode over a stale Wi-Fi one`() {
        val status = StatusMapper.map(wifiSaysAuto, bluetooth.copy(workMode = 1), VenusModel.VenusE3)
        assertEquals(WorkMode.Manual, status?.workMode)
    }

    @Test
    fun `Wi-Fi fills in modes Bluetooth has no code for`() {
        val status = StatusMapper.map(WifiSnapshot(mode = EsModeDto(mode = "Passive", soc = 80)), bluetooth.copy(workMode = 9), VenusModel.VenusE3)
        assertEquals(WorkMode.Passive, status?.workMode)
    }

    @Test
    fun `without Bluetooth, Wi-Fi decides`() {
        assertEquals(WorkMode.SelfConsumption, StatusMapper.map(wifiSaysAuto, null, VenusModel.VenusE3)?.workMode)
    }

    @Test
    fun `stored energy follows the live Bluetooth reading, not a stale Wi-Fi one`() {
        val staleWifi = WifiSnapshot(battery = BatteryDto(soc = 74, remainingWh = 3800.0))
        assertEquals(4740L, StatusMapper.map(staleWifi, bluetooth.copy(remainingEnergyWh = 4740), VenusModel.VenusE3)?.storedEnergy?.wattHours)
        assertEquals(3800L, StatusMapper.map(staleWifi, null, VenusModel.VenusE3)?.storedEnergy?.wattHours)
    }

    private companion object {
        /** Venus E 3.0 STATE payload length seen on hardware (frame length 0x8b minus header and checksum). */
        const val STATE_PAYLOAD = 0x8b - 5
    }
}
