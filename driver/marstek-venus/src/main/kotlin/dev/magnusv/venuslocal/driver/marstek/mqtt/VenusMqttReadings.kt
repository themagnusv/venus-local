package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.driver.marstek.StatusMapper
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import java.time.Instant

/**
 * Readings from the battery's MQTT status (`cd=1,...`) for the home hub, which records history from
 * it instead of polling the battery's local API. Same mapping the app uses for a Bluetooth reading.
 */
object VenusMqttReadings {
    /** [model] is the device's display or API name ("Venus E 3.0"); unknown names are read as an E 3.0. */
    fun status(payload: String, model: String?, at: Instant): BatteryStatus? {
        val parsed = MqttStatus.parse(payload)
        val venus = model?.let { VenusModel.entries.firstOrNull { m -> m.displayName == it } ?: VenusModel.fromApiName(it) } ?: VenusModel.VenusE3
        val status = StatusMapper.map(null, parsed.toRuntime(), venus, now = at) ?: return null
        // UPS is "manual + reserved slot 9 enabled", as in the app.
        val upsOn = parsed.slots.firstOrNull { it.index == ScheduleCodec.UPS_SLOT }?.rule?.enabled == true
        return if (status.workMode == WorkMode.Manual && upsOn) status.copy(workMode = WorkMode.Ups) else status
    }

    /** The Control firmware the battery runs (`dev_n`). */
    fun firmware(payload: String): Int? = MqttStatus.parse(payload).controlVersion

    /** The protection flags (`ei`, `eb`) as sent; kept as text, their meaning is only partly known. */
    fun protectionFlags(payload: String): Map<String, String> = MqttStatus.parse(payload).raw.filterKeys { it == "ei" || it == "eb" }

    /** Wi-Fi signal in dBm. */
    fun wifiRssi(payload: String): Int? = MqttStatus.parse(payload).wifiRssi

    /** The answer to a BMS read (`cd=14`); null for anything else. */
    fun bms(payload: String): MqttBms? = MqttBms.parse(payload)
}
