package dev.magnusv.venuslocal.driver.marstek.features

import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusE3
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.hm.HmRequests
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttCommands
import dev.magnusv.venuslocal.driver.marstek.spec.Feature
import dev.magnusv.venuslocal.driver.marstek.spec.feature
import dev.magnusv.venuslocal.driver.marstek.spec.from
import java.time.LocalDateTime

/**
 * Everything the Venus family can do, and on which models, firmware and channels: the single source
 * of truth for "which unit can do what, and how". To support something new, add a feature (or a
 * route to one) in the file for its area; it appears for every unit that qualifies and stays hidden
 * for the rest. Firmware numbers are Control/EMS release lines (`ver` in the Wi-Fi API, `dev_ver`
 * over Bluetooth), see [dev.magnusv.venuslocal.driver.marstek.spec.VenusFirmware].
 */
internal object VenusFeatures {
    /** Live readings; polled by the device itself. */
    val Status = feature<Nothing>("Status") {
        wifi()
        bluetooth(BLUETOOTH_MODELS)
    }

    /**
     * Model, serial, addresses and firmware versions; read by the details capability. Over MQTT only
     * what the status carries (firmware parts, Wi-Fi network and signal), with no request of its own.
     */
    val DeviceDetails = feature<Nothing>("DeviceDetails") {
        wifi()
        bluetooth(BLUETOOTH_MODELS)
        mqtt()
    }

    /** Observed on the E 3.0 only (vendor-app capture); other models likely share it but are unverified. */
    val WifiSetup = feature<Nothing>("WifiSetup") {
        bluetooth(setOf(VenusE3), readable = false)
    }

    /**
     * Control firmware only; confirmed on a Venus D and an E 3.0 by the reference project. The E v1/v2
     * has no Bluetooth update. The transfer itself lives in `ota/`.
     */
    val FirmwareUpdate = feature<Nothing>("FirmwareUpdate") {
        bluetooth(MODERN_BLUETOOTH, readable = false)
    }

    val Clock = feature<LocalDateTime>("Clock") {
        bluetooth(BLUETOOTH_MODELS, readable = false) { session.send(HmCommand.SET_TIME, HmRequests.time(it)) }
        // The battery echoes the time it applied (`cd=4,2026-11-22 0:40:0`); nothing in the status to check.
        mqtt(readable = false) { link.write(MqttCommands.time(it)) { null } }
    }

    /** [Int]: 1 erases everything, 2 the settings only; the same codes over both channels (Open API Rev 3.1.2 §3.8.5). */
    val FactoryReset = feature<Int>("FactoryReset") {
        bluetooth(MODERN_BLUETOOTH, readable = false) { session.send(HmCommand.FACTORY_RESET, HmRequests.factoryReset(it)) }
        wifi(firmware = from(SYS_FIRMWARE), readable = false) { api.factoryReset(it) }
    }

    /** Every feature, for listings and the generated coverage table; settings that share a command appear once. */
    val all: List<Feature<*>> by lazy {
        val s = SettingFeatures
        listOf(
            Status,
            ModeFeatures.SelfConsumption, ModeFeatures.Manual, ModeFeatures.Ai, ModeFeatures.Ups, ModeFeatures.Passive,
            ScheduleFeatures.Schedule,
            s.DepthOfDischarge.feature, s.MaxChargePower.feature, s.MaxDischargePower.feature, s.PowerClass.feature,
            s.BackupPower.feature, s.LedLight.feature, s.Bluetooth.feature, s.PeakShaving.feature, s.GridTargetOffset.feature,
            s.SurplusFeedIn.feature, s.LocalApi.feature,
            Clock, FactoryReset, DeviceDetails, WifiSetup, FirmwareUpdate,
        )
    }
}
