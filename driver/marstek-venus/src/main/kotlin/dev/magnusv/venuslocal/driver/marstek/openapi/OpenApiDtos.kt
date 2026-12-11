package dev.magnusv.venuslocal.driver.marstek.openapi

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Response shapes of the Wi-Fi Open API (Marstek Open API Rev 3.1.2, https://static-eu.marstekcloud.com/ems/resource/agreement/MarstekDeviceOpenApi.pdf). All fields optional. */

@Serializable
internal data class DeviceDto(
    val device: String? = null,
    val ver: Int? = null,
    @SerialName("ble_mac") val bleMac: String? = null,
    @SerialName("wifi_mac") val wifiMac: String? = null,
    @SerialName("wifi_name") val wifiName: String? = null,
    val ip: String? = null,
)

/** Power sign (per Marstek's own client library): `ongrid_power` > 0 discharging, < 0 charging. */
@Serializable
internal data class EsStatusDto(
    @SerialName("bat_soc") val soc: Int? = null,
    @SerialName("bat_cap") val capacityWh: Int? = null,
    @SerialName("pv_power") val pvPower: Int? = null,
    @SerialName("ongrid_power") val ongridPower: Int? = null,
    @SerialName("offgrid_power") val offgridPower: Int? = null,
    @SerialName("bat_power") val batPower: Int? = null,
    @SerialName("total_grid_output_energy") val totalGridOutputWh: Long? = null,
    @SerialName("total_grid_input_energy") val totalGridInputWh: Long? = null,
    @SerialName("total_load_energy") val totalLoadWh: Long? = null,
)

@Serializable
internal data class EsModeDto(
    val mode: String? = null,
    @SerialName("ongrid_power") val ongridPower: Int? = null,
    @SerialName("offgrid_power") val offgridPower: Int? = null,
    @SerialName("bat_soc") val soc: Int? = null,
)

@Serializable
internal data class BatteryDto(
    val soc: Int? = null,
    @SerialName("charg_flag") val chargeAllowed: Boolean? = null,
    @SerialName("dischrg_flag") val dischargeAllowed: Boolean? = null,
    @SerialName("bat_temp") val temperature: Double? = null,
    @SerialName("bat_capacity") val remainingWh: Double? = null,
    @SerialName("rated_capacity") val ratedWh: Double? = null,
)

@Serializable
internal data class WifiDto(
    val ssid: String? = null,
    val rssi: Int? = null,
    @SerialName("sta_ip") val ip: String? = null,
)

@Serializable
internal data class SetResultDto(@SerialName("set_result") val ok: Boolean? = null)
