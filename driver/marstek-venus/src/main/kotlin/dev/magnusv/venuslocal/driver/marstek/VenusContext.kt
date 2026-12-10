package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.driver.marstek.ble.BluetoothSessions
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttLink
import dev.magnusv.venuslocal.driver.marstek.openapi.VenusOpenApi
import dev.magnusv.venuslocal.driver.marstek.spec.Action
import dev.magnusv.venuslocal.driver.marstek.spec.BluetoothCall
import dev.magnusv.venuslocal.driver.marstek.spec.Channel
import dev.magnusv.venuslocal.driver.marstek.spec.Feature
import dev.magnusv.venuslocal.driver.marstek.spec.MqttCall
import dev.magnusv.venuslocal.driver.marstek.spec.Route
import dev.magnusv.venuslocal.driver.marstek.spec.WifiCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn

/** Everything a capability needs, plus the policy for choosing a channel per write. */
internal class VenusContext(
    val model: VenusModel,
    val firmware: StateFlow<Int>,
    private val apiProvider: () -> VenusOpenApi?,
    val wifiOnline: StateFlow<Boolean>,
    val bluetooth: BluetoothSessions?,
    /** Live Bluetooth STATE; null while there's no link. */
    val runtime: StateFlow<RuntimeInfo?>,
    val scope: CoroutineScope,
    val refreshWifi: suspend () -> Unit,
    /** The battery reported its control firmware version (`dev_ver`) over Bluetooth. */
    val noteFirmware: (Int) -> Unit = {},
    /** The battery's MQTT link through the home hub; null without a hub. */
    val mqtt: MqttLink? = null,
    /** The app's testing switch: offer untested routes too. */
    val untested: StateFlow<Boolean> = MutableStateFlow(false),
    /** Last known schedule slots; modes and UPS depend on them too. */
    val schedule: ScheduleStore = ScheduleStore(),
) {
    /** Settings as last reported over MQTT, in the Bluetooth STATE shape. */
    val mqttRuntime: StateFlow<RuntimeInfo?> = (mqtt?.status ?: MutableStateFlow(null))
        .map { it?.toRuntime() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Every fresh reading of the settings, from Bluetooth or MQTT. */
    val readings: Flow<RuntimeInfo> = merge(runtime.filterNotNull(), mqttRuntime.filterNotNull())

    /** The newest settings reading: Bluetooth while linked, MQTT otherwise. */
    val latest: StateFlow<RuntimeInfo?> = combine(runtime, mqttRuntime) { ble, mqtt -> ble ?: mqtt }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Current value of every setting this device has. */
    val known = KnownValues(scope, readings, model)

    /** Current Wi-Fi API; the address can change if the battery moves to a new IP. */
    val api: VenusOpenApi? get() = apiProvider()

    fun <T> routes(feature: Feature<T>): List<Route<T>> = feature.routesFor(model, firmware.value, untested.value)
        .filter {
            when (it.channel) {
                Channel.Wifi -> api != null
                Channel.Bluetooth -> bluetooth != null
                Channel.Mqtt -> mqtt?.available?.value == true
            }
        }

    fun supports(feature: Feature<*>) = routes(feature).isNotEmpty()

    fun has(feature: Feature<*>, channel: Channel) = routes(feature).any { it.channel == channel }

    /** Whether the current value can be read back, over Bluetooth or MQTT. */
    fun readable(feature: Feature<*>) =
        routes(feature).any { (it.channel == Channel.Bluetooth || it.channel == Channel.Mqtt) && it.readable }

    /**
     * Does [feature] with [value] over the best available channel:
     * 1. Bluetooth if it's already connected (it can read the result back),
     * 2. otherwise MQTT through the home hub if the battery answers there (also read back),
     * 3. otherwise Wi-Fi if this unit has an Open API route and the battery answers,
     * 4. otherwise connect Bluetooth now,
     * 5. otherwise try MQTT or Wi-Fi anyway.
     */
    suspend fun <T> perform(feature: Feature<T>, value: T) {
        val routes = routes(feature).filter { it.action != null && it.usable(this) }
        fun <A : Action<T>> action(channel: Channel): A? {
            @Suppress("UNCHECKED_CAST")
            return routes.firstOrNull { it.channel == channel }?.action as A?
        }
        val ble = action<Action.Bluetooth<T>>(Channel.Bluetooth)
        val mqttAction = action<Action.Mqtt<T>>(Channel.Mqtt)
        val wifi = action<Action.Wifi<T>>(Channel.Wifi)
        val link = this.mqtt
        val bt = bluetooth
        val live = bt?.session?.value
        suspend fun viaWifi() {
            wifi!!.run(WifiCall(this, api!!), value)
            refreshWifi()
        }
        when {
            ble != null && live != null && bt.state.value == ConfigLinkState.Ready -> ble.run(BluetoothCall(this, live), value)
            mqttAction != null && link != null && link.online.value -> mqttAction.run(MqttCall(this, link), value)
            wifi != null && api != null && wifiOnline.value -> viaWifi()
            ble != null && bt != null -> bt.withSession { ble.run(BluetoothCall(this, it), value) }
            mqttAction != null && link != null -> mqttAction.run(MqttCall(this, link), value)
            wifi != null && api != null -> viaWifi()
            else -> throw UnsupportedOperationException("$feature isn't available on this unit")
        }
    }
}
