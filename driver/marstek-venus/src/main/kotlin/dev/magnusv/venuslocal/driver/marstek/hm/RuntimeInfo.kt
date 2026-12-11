package dev.magnusv.venuslocal.driver.marstek.hm

import dev.magnusv.venuslocal.driver.marstek.VenusModel

/**
 * Parsed STATE (0x03) response. Fields a model doesn't report stay null.
 * Offsets: docs/ble-protocol.md §3.1.
 */
internal data class RuntimeInfo(
    val backupLoadPower: Int?,
    val acOutputPower: Int?,
    val inverterState: Int?,
    val remainingEnergyWh: Int?,
    val soc: Int?,
    val chargedTodayWh: Long?,
    val chargedMonthWh: Long?,
    val dischargedTodayWh: Long?,
    val dischargedMonthWh: Long?,
    val workMode: Int?,
    val chargedTotalWh: Long?,
    val dischargedTotalWh: Long?,
    val backupPower: Boolean?,
    val chargeLimit: Int?,
    val dischargeLimit: Int?,
    val commModuleVersion: String?,
    val localApiEnabled: Boolean?,
    val localApiPort: Int?,
    val batteryPower: Int?,
    val gridPower: Int?,
    val bluetoothEnabled: Boolean?,
    val depthOfDischarge: Int?,
    val selfControlOffset: Int?,
    val ledOn: Boolean?,
    val surplusFeedIn: Boolean?,
    val mpptPower: List<Int>?,
) {
    companion object {
        fun parse(payload: ByteArray, model: VenusModel): RuntimeInfo {
            val r = ByteReader(payload)
            val layout = Layout.of(model, payload.size)
            return RuntimeInfo(
                backupLoadPower = r.i16(0),
                acOutputPower = r.i16(2),
                inverterState = r.u8(4),
                remainingEnergyWh = r.i16(9)?.times(10),
                soc = r.u8(11),
                chargedTodayWh = r.u32(14)?.times(10),
                chargedMonthWh = r.u32(18),
                dischargedTodayWh = r.u32(22)?.times(10),
                dischargedMonthWh = r.u32(26)?.times(10),
                workMode = r.u8(38),
                chargedTotalWh = r.u32(41)?.times(10),
                dischargedTotalWh = r.u32(45)?.times(10),
                backupPower = r.bool(49),
                chargeLimit = r.u16(72),
                dischargeLimit = r.u16(74),
                commModuleVersion = r.ascii(81, 12),
                localApiEnabled = layout.localApi?.let(r::bool),
                localApiPort = layout.localApiPort?.let(r::u16),
                batteryPower = layout.batteryPower?.let(r::i16),
                gridPower = layout.gridPower?.let(r::i16),
                bluetoothEnabled = layout.bluetooth?.let(r::bool),
                depthOfDischarge = layout.dod?.let(r::u8),
                selfControlOffset = layout.selfControlOffset?.let(r::i16),
                ledOn = layout.led?.let(r::bool),
                surplusFeedIn = layout.surplusFeedIn?.let(r::bool),
                mpptPower = layout.mppt?.mapNotNull { r.u16(it)?.div(10) },
            )
        }
    }

    /** Where each model keeps its extended fields. Null = not reported by that layout. */
    private class Layout(
        val localApi: Int? = null,
        val localApiPort: Int? = null,
        val batteryPower: Int? = null,
        val gridPower: Int? = null,
        val bluetooth: Int? = null,
        val dod: Int? = null,
        val selfControlOffset: Int? = null,
        val led: Int? = null,
        val surplusFeedIn: Int? = null,
        val mppt: List<Int>? = null,
    ) {
        companion object {
            fun of(model: VenusModel, size: Int): Layout = when {
                model == VenusModel.VenusE3 && size >= 125 -> Layout(
                    localApi = 101, localApiPort = 105,
                    batteryPower = 112, gridPower = 116,
                    bluetooth = 120, dod = 121, selfControlOffset = 122, led = 124,
                )
                (model == VenusModel.VenusA || model == VenusModel.VenusD) && size >= 153 -> Layout(
                    localApi = 101, localApiPort = 105,
                    mppt = listOf(107, 110, 113, 116),
                    surplusFeedIn = 133,
                    batteryPower = 140, gridPower = 144,
                    bluetooth = 148, dod = 149, selfControlOffset = 150, led = 152,
                )
                model == VenusModel.VenusE && size >= 111 -> Layout(
                    localApi = 101, localApiPort = 102, bluetooth = 109, dod = 110,
                )
                size >= 107 -> Layout(localApi = 101, localApiPort = 105)
                else -> Layout()
            }
        }
    }
}
