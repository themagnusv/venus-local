package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.driver.marstek.features.ModeFeatures
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures
import dev.magnusv.venuslocal.driver.marstek.features.SettingFeatures
import dev.magnusv.venuslocal.driver.marstek.features.VenusFeatures
import dev.magnusv.venuslocal.driver.marstek.spec.Channel
import dev.magnusv.venuslocal.driver.marstek.spec.Feature
import dev.magnusv.venuslocal.driver.marstek.spec.VenusFirmware
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureSpecTest {
    private val dod = SettingFeatures.DepthOfDischarge.feature

    @Test fun `E3 on 148 sets DoD over Bluetooth or MQTT`() {
        assertEquals(listOf(Channel.Bluetooth, Channel.Mqtt), dod.routesFor(VenusModel.VenusE3, 148).map { it.channel })
    }

    @Test fun `E3 on 150 gains a Wi-Fi route for DoD, readable routes stay preferred`() {
        assertEquals(listOf(Channel.Bluetooth, Channel.Mqtt, Channel.Wifi), dod.routesFor(VenusModel.VenusE3, 150).map { it.channel })
    }

    @Test fun `MQTT routes verified on the E3 only, the rest need the testing switch`() {
        fun mqtt(feature: Feature<*>, model: VenusModel = VenusModel.VenusE3, untested: Boolean = false) =
            feature.routesFor(model, 148, untested).any { it.channel == Channel.Mqtt }
        val s = SettingFeatures
        listOf(ModeFeatures.Manual, ModeFeatures.SelfConsumption, ModeFeatures.Ai, ModeFeatures.Ups, ScheduleFeatures.Schedule,
            s.DepthOfDischarge.feature, s.MaxChargePower.feature, s.LedLight.feature, s.BackupPower.feature, s.Bluetooth.feature,
            s.PowerClass.feature, s.LocalApi.feature, VenusFeatures.Clock).forEach { assertTrue(it.name, mqtt(it)) }
        // Bluetooth over MQTT is write-only: the status doesn't follow it.
        assertFalse(s.Bluetooth.feature.routesFor(VenusModel.VenusE3, 148).first { it.channel == Channel.Mqtt }.readable)
        assertFalse(mqtt(s.LedLight.feature, VenusModel.VenusD))
        assertTrue(mqtt(s.LedLight.feature, VenusModel.VenusD, untested = true))
        assertFalse(mqtt(VenusFeatures.FirmwareUpdate, untested = true))
    }

    @Test fun `E3 has no free discharge limit and no surplus feed-in`() {
        assertFalse(SettingFeatures.MaxDischargePower.feature.supports(VenusModel.VenusE3, 999))
        assertFalse(SettingFeatures.SurplusFeedIn.feature.supports(VenusModel.VenusE3, 999))
        assertTrue(SettingFeatures.SurplusFeedIn.feature.supports(VenusModel.VenusD, 150))
    }

    @Test fun `peak shaving needs firmware 150`() {
        assertFalse(SettingFeatures.PeakShaving.feature.supports(VenusModel.VenusE3, 148))
        assertTrue(SettingFeatures.PeakShaving.feature.supports(VenusModel.VenusE3, 150))
    }

    @Test fun `test versions count as their release line`() {
        assertFalse(SettingFeatures.PeakShaving.feature.supports(VenusModel.VenusE3, 1476)) // 147.6
        assertTrue(SettingFeatures.PeakShaving.feature.supports(VenusModel.VenusE3, 1511)) // 151.1
    }

    @Test fun `special builds count as the release they are built on`() {
        assertEquals(151, VenusFirmware.line(401))
        assertTrue(SettingFeatures.PeakShaving.feature.supports(VenusModel.VenusE3, 401))
        // A special build nobody has compared yet gets only what needs no particular firmware.
        assertEquals(0, VenusFirmware.line(402))
        assertFalse(SettingFeatures.PeakShaving.feature.supports(VenusModel.VenusE3, 402))
        assertTrue(SettingFeatures.LedLight.feature.supports(VenusModel.VenusE3, 402))
    }

    @Test fun `settings that share one command are listed once`() {
        assertEquals(1, VenusFeatures.all.count { it.name == "LocalApi" })
        assertEquals(VenusFeatures.all.size, VenusFeatures.all.map { it.name }.toSet().size)
    }

    @Test fun `firmware update on modern units only`() {
        assertTrue(VenusFeatures.FirmwareUpdate.supports(VenusModel.VenusE3, 148))
        assertFalse(VenusFeatures.FirmwareUpdate.supports(VenusModel.VenusE, 999))
        assertFalse(VenusFeatures.FirmwareUpdate.supports(VenusModel.VenusC, 999))
    }

    @Test fun `model names resolve`() {
        assertEquals(VenusModel.VenusE3, VenusModel.fromApiName("VenusE 3.0"))
        assertEquals(VenusModel.VenusE3, VenusModel.fromApiName("VenusE3.0")) // Control 151
        assertEquals(VenusModel.VenusE, VenusModel.fromApiName("VenusE"))
        assertEquals(VenusModel.VenusE3, VenusModel.fromBleName("MST_VNSE3_e4f5"))
    }
}
