package dev.magnusv.venuslocal.core.device.driver

import dev.magnusv.venuslocal.core.device.link.BleConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/** What the platform hands to drivers. Keeps drivers free of Android types. */
class DriverEnvironment(
    val scope: CoroutineScope,
    /** Null where there's no Bluetooth (the home server); drivers then use Wi-Fi only. */
    val ble: BleConnector?,
    val network: LocalNetwork,
    /** False while the app is in the background; drivers pause polling. */
    val foreground: StateFlow<Boolean> = MutableStateFlow(true),
    /** Small per-device key/value cache that survives restarts (last known state, etc.). */
    val storage: DeviceStorage = DeviceStorage.InMemory(),
    val log: (String) -> Unit = {},
    /** How often drivers refresh live state. The app wants seconds; a 24/7 collector can go easy on the device. */
    val pollIntervalMillis: Long = 5_000,
    /** Where to keep a device's vendor-cloud configuration backup current; null when there's nowhere to. */
    val configBackup: ConfigBackupSink? = null,
    /** The home hub's MQTT link to the batteries; null when there's no hub. */
    val mqtt: MqttRelay? = null,
    /** Testing aid ("all limitations off"): also offer controls on routes not yet verified on hardware. */
    val untested: StateFlow<Boolean> = MutableStateFlow(false),
)

/**
 * Reaches a battery over Wi-Fi through the home hub's MQTT broker, the way the vendor app goes
 * through its cloud. [deviceKey] is the battery's Bluetooth MAC without separators (`0a1b2c3de4f5`),
 * the same on every phone.
 */
interface MqttRelay {
    /** The battery's last status answer, or null when the hub has none for it (or there's no hub). */
    suspend fun status(deviceKey: String): MqttReading?

    /** Sends one request (`cd=59,led=0`); fails when the hub can't be reached. */
    suspend fun send(deviceKey: String, payload: String): MqttReply

    /**
     * The batteries the hub records, so they can be added without asking the battery anything.
     * Empty when there's no hub; fails when it can't be reached.
     */
    suspend fun devices(): List<HubDevice> = emptyList()
}

/** A battery as the hub knows it; [id] is the driver's device id (the Bluetooth MAC for Marstek). */
data class HubDevice(val id: String, val name: String, val model: String, val host: String?, val firmware: Int?, val lastSeen: Instant?)

/** A status answer as the battery sent it (`cd=1,...`). [online]: the battery still answers. */
data class MqttReading(val payload: String, val at: Instant, val online: Boolean)

/** [answer] to a request and, for changes, a status read right after it; null when unanswered. */
data class MqttReply(val answer: String?, val status: MqttReading?)

/**
 * Keeps the configuration backup a device fetches from its (stand-in) cloud in line with the device.
 * Some firmware restores that backup after every settings change, so a stale copy undoes changes.
 * [fields] use the vendor backup's own keys; the driver decides which it can vouch for.
 */
fun interface ConfigBackupSink {
    suspend fun update(deviceSerial: String, fields: Map<String, String>)
}

interface LocalNetwork {
    /** IPv4 address of the phone on the current Wi-Fi, e.g. "192.168.0.101", or null when off Wi-Fi. */
    fun localIpv4(): String?

    /** Prefix length of the current Wi-Fi subnet (24 for a typical home network). */
    fun prefixLength(): Int?
}

/** Persistent scratch space for drivers. Values are opaque strings; keys are driver-defined. */
interface DeviceStorage {
    fun get(deviceId: String, key: String): String?
    fun put(deviceId: String, key: String, value: String?)

    /** Drops everything kept for [deviceId], e.g. when the user removes the device. */
    fun clear(deviceId: String)

    class InMemory : DeviceStorage {
        private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
        override fun get(deviceId: String, key: String) = map["$deviceId/$key"]
        override fun put(deviceId: String, key: String, value: String?) {
            if (value == null) map.remove("$deviceId/$key") else map["$deviceId/$key"] = value
        }

        override fun clear(deviceId: String) {
            map.keys.removeIf { it.startsWith("$deviceId/") }
        }
    }
}
