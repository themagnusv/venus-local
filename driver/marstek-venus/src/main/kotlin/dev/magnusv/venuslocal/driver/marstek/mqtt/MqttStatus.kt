package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import dev.magnusv.venuslocal.driver.marstek.hm.le16

/**
 * Parsed answer to `cd=01` on the MQTT request topic: `cd=1,key=value,...` (older firmware leaves out
 * the `cd=1`). Fields a firmware doesn't report stay null; [raw] keeps every pair, known or not.
 * Field table and units: docs/mqtt-protocol.md.
 */
internal data class MqttStatus(
    val raw: Map<String, String>,
    val soc: Int?,
    val remainingEnergyWh: Int?,
    /** Measured at the battery: + charging, − discharging. */
    val batteryPower: Int?,
    /** AC on the grid side: − charging, + discharging. */
    val gridPower: Int?,
    val backupLoadPower: Int?,
    /** `grd_t`: 0 sleep, 1 standby, 2 charging, 3 discharging, 4 backup (off-grid), 5 OTA, 6 bypass. */
    val inverterState: Int?,
    val chargedTodayWh: Long?,
    val chargedMonthWh: Long?,
    val dischargedTodayWh: Long?,
    val dischargedMonthWh: Long?,
    val chargedTotalWh: Long?,
    val dischargedTotalWh: Long?,
    /** `wor_m`: 0 self-consumption, 1 manual, 2 trading, 5 AI. */
    val workMode: Int?,
    val slots: List<ScheduleCodec.Slot>,
    val backupPower: Boolean?,
    val chargeLimit: Int?,
    val dischargeLimit: Int?,
    val depthOfDischarge: Int?,
    val ledOn: Boolean?,
    val localApiEnabled: Boolean?,
    val localApiPort: Int?,
    val surplusFeedIn: Boolean?,
    val peakShaving: Boolean?,
    val peakShavingPower: Int?,
    val errorCode: Int?,
    val warningCode: Int?,
    val wifiName: String?,
    /** dBm, from `wif_s` (reported without the sign). */
    val wifiRssi: Int?,
    val controlVersion: Int?,
    val bmsVersion: Int?,
    val inverterVersion: Int?,
    val commModuleVersion: String?,
) {
    /**
     * The same values as a Bluetooth STATE reading, so settings read either one. Fields MQTT doesn't
     * carry (or that mean something else there, like `ble`) stay null.
     */
    fun toRuntime() = RuntimeInfo(
        backupLoadPower = backupLoadPower,
        acOutputPower = null,
        inverterState = inverterState,
        remainingEnergyWh = remainingEnergyWh,
        soc = soc,
        chargedTodayWh = chargedTodayWh,
        chargedMonthWh = chargedMonthWh,
        dischargedTodayWh = dischargedTodayWh,
        dischargedMonthWh = dischargedMonthWh,
        workMode = workMode,
        chargedTotalWh = chargedTotalWh,
        dischargedTotalWh = dischargedTotalWh,
        backupPower = backupPower,
        chargeLimit = chargeLimit,
        dischargeLimit = dischargeLimit,
        commModuleVersion = commModuleVersion,
        localApiEnabled = localApiEnabled,
        localApiPort = localApiPort,
        batteryPower = batteryPower,
        gridPower = gridPower,
        bluetoothEnabled = null,
        depthOfDischarge = depthOfDischarge,
        selfControlOffset = null,
        ledOn = ledOn,
        surplusFeedIn = surplusFeedIn,
        mpptPower = null,
    )

    /** The status as text again; [parse] reads it back. */
    fun payload(): String = raw.entries.joinToString(",") { "${it.key}=${it.value}" }

    /** The slots in the Bluetooth 0x0A layout, so the schedule store takes them as they are; null if incomplete. */
    fun schedulePayload(): ByteArray? {
        if (slots.size != ScheduleCodec.SLOT_COUNT) return null
        return slots.sortedBy { it.index }.fold(ByteArray(0)) { acc, slot ->
            val f = raw["tim_${slot.index}"]!!.split('|').map(String::toInt)
            acc + byteArrayOf(f[0].toByte(), f[1].toByte(), f[2].toByte(), f[3].toByte(), f[4].toByte()) + le16(f[5]) + byteArrayOf(f[6].toByte())
        }
    }

    companion object {
        fun parse(payload: String): MqttStatus {
            val raw = payload.trim().split(',').mapNotNull { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) null else pair.substring(0, eq).trim() to pair.substring(eq + 1).trim()
            }.toMap()
            fun int(key: String) = raw[key]?.toIntOrNull()
            fun wh(key: String) = raw[key]?.toLongOrNull()?.times(10)
            fun flag(key: String) = int(key)?.let { it != 0 }
            fun first(key: String) = raw[key]?.substringBefore('|')?.toIntOrNull()
            return MqttStatus(
                raw = raw,
                soc = int("cel_c"),
                remainingEnergyWh = int("cel_p")?.times(10),
                batteryPower = int("bp"),
                gridPower = int("grd_o"),
                backupLoadPower = int("grd_f"),
                inverterState = int("grd_t"),
                chargedTodayWh = wh("ele_d"),
                chargedMonthWh = wh("ele_m"),
                dischargedTodayWh = wh("grd_d"),
                dischargedMonthWh = wh("grd_m"),
                chargedTotalWh = wh("tot_i"),
                dischargedTotalWh = wh("tot_o"),
                workMode = int("wor_m"),
                slots = (0 until ScheduleCodec.SLOT_COUNT).mapNotNull { i -> raw["tim_$i"]?.let { slot(i, it) } },
                backupPower = flag("bac_u"),
                chargeLimit = int("mcp_w"),
                dischargeLimit = int("mdp_w"),
                depthOfDischarge = int("dod"),
                ledOn = flag("led"),
                localApiEnabled = flag("api"),
                localApiPort = int("port"),
                surplusFeedIn = first("fu")?.let { it != 0 },
                peakShaving = flag("peak_status"),
                peakShavingPower = int("peak_power"),
                errorCode = int("err_t"),
                warningCode = int("err_a"),
                wifiName = raw["wifi_n"],
                wifiRssi = int("wif_s")?.let { -it },
                controlVersion = int("dev_n"),
                bmsVersion = int("bms_v"),
                inverterVersion = int("inv_v"),
                commModuleVersion = raw["fc_v"],
            )
        }

        /** `sh|sm|eh|em|days|power|enabled`, the same fields as a Bluetooth 0x0A slot. */
        private fun slot(index: Int, value: String): ScheduleCodec.Slot? {
            val f = value.split('|').map { it.toIntOrNull() ?: return null }
            if (f.size != 7) return null
            return ScheduleCodec.slot(index, f[0], f[1], f[2], f[3], f[4], f[5], f[6] != 0)
        }
    }
}
