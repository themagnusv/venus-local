package dev.magnusv.venuslocal.server.hub.devices

import java.util.concurrent.ConcurrentHashMap

/**
 * What the hub learns about each battery beside its status: the BMS temperature (the MQTT status has
 * none) and the Wi-Fi signal. The collector writes them as they arrive; the API adds them to the live
 * status. Nothing extra is asked of the battery.
 */
class LiveReadings {
    data class Extras(val temperatureC: Double?, val wifiRssi: Int?)

    private val byDevice = ConcurrentHashMap<String, Extras>()

    fun put(deviceId: String, extras: Extras) {
        byDevice[deviceId] = extras
    }

    operator fun get(deviceId: String): Extras? = byDevice[deviceId]

    fun remove(deviceId: String) {
        byDevice.remove(deviceId)
    }
}
