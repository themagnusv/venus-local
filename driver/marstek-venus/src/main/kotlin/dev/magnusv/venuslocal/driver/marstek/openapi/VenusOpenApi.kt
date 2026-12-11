package dev.magnusv.venuslocal.driver.marstek.openapi

import dev.magnusv.venuslocal.transport.udp.UdpJsonRpcClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Typed wrapper around the Wi-Fi Open API. One method per documented call. */
internal class VenusOpenApi(private val rpc: UdpJsonRpcClient) {

    suspend fun device(): DeviceDto = get("Marstek.GetDevice", buildJsonObject { put("ble_mac", "0") })
    suspend fun status(): EsStatusDto = get("ES.GetStatus")
    suspend fun mode(): EsModeDto = get("ES.GetMode")
    suspend fun battery(): BatteryDto = get("Bat.GetStatus")
    suspend fun wifi(): WifiDto = get("Wifi.GetStatus")

    suspend fun setAuto() = setMode("Auto") { putJsonObject("auto_cfg") { put("enable", 1) } }
    suspend fun setAi() = setMode("AI") { putJsonObject("ai_cfg") { put("enable", 1) } }
    suspend fun setUps() = setMode("UPS") { putJsonObject("ups_cfg") { put("enable", 1) } }

    /** Switches to manual without a slot config, which keeps the stored schedule intact. */
    suspend fun setManual() = setMode("Manual") {}

    /** [watts] positive = discharge, negative = charge. */
    suspend fun setPassive(watts: Int, seconds: Int) = setMode("Passive") {
        putJsonObject("passive_cfg") {
            put("power", watts)
            put("cd_time", seconds)
        }
    }

    // SYS commands, firmware 150+. Write-only.
    suspend fun setDepthOfDischarge(percent: Int) = set("DOD.SET", buildJsonObject { put("value", percent) })
    suspend fun setLed(on: Boolean) = set("Led.Ctrl", buildJsonObject { put("state", if (on) 1 else 0) })
    /** Note the inverted flag: 0 keeps Bluetooth advertising on, 1 turns it off. */
    suspend fun setBluetooth(on: Boolean) = set("Ble.Adv", buildJsonObject { put("enable", if (on) 0 else 1) })
    suspend fun setPowerClass(watts: Int) = set("Set.Ver", buildJsonObject { put("version", watts) })
    /** 1 = reset and clear energy history, 2 = reset and keep history. */
    suspend fun factoryReset(type: Int) = set("Reset.Factory", buildJsonObject { put("type", type) })

    private suspend fun setMode(mode: String, config: JsonObjectBuilder.() -> Unit) =
        set("ES.SetMode", buildJsonObject {
            put("id", 0)
            putJsonObject("config") {
                put("mode", mode)
                config()
            }
        })

    private suspend fun set(method: String, params: JsonObject) {
        val result: SetResultDto = get(method, params)
        if (result.ok == false) throw RejectedException(method)
    }

    private suspend inline fun <reified T> get(method: String, params: JsonObject = UdpJsonRpcClient.DEFAULT_PARAMS): T =
        json.decodeFromJsonElement(rpc.call(method, params))

    class RejectedException(method: String) : Exception("The battery refused $method")

    private companion object {
        val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    }
}
