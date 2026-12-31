package dev.magnusv.venuslocal.server.hub.devices

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.device.driver.DeviceDriver
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.HubDevice
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.status.EnergyRate
import dev.magnusv.venuslocal.core.device.status.TimeLeft
import dev.magnusv.venuslocal.core.model.BatteryStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The recorded batteries as devices, run by the same driver as the app and reached only through
 * [relay] (the MQTT gateway). A hosted device sends nothing on its own: its status comes from the
 * gateway's copy, and only changes submitted to its [Hosted.changes] reach the battery, through the
 * gateway's one queue. It never uses the battery's local API, which Control 148 can't take polling on.
 */
class DeviceHost(
    private val driver: DeviceDriver,
    private val relay: MqttRelay,
    /** The batteries the hub records; asked again every [REFRESH_MILLIS] so new ones appear. */
    private val batteries: suspend () -> List<HubDevice>,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    /** Stores a new name for a battery; false when the hub has no such battery. */
    private val renameRecord: suspend (id: String, name: String) -> Boolean = { _, _ -> false },
    /** Forgets a battery everywhere in the hub (record, history, recording); false when there was none. */
    private val forgetRecord: suspend (id: String) -> Boolean = { false },
    /** Also offer controls on routes not yet verified on hardware (UNTESTED_ROUTES=1). */
    untested: Boolean = false,
    /** Temperature and Wi-Fi signal the collector learns beside the status. */
    private val readings: LiveReadings? = null,
) {
    /**
     * A battery: its hub record (kept current: renames, firmware), the device, the queue its changes go
     * through one at a time like the app's, and each status with the time left at its rate.
     */
    class Hosted(record: HubDevice, val device: Device, changesOf: (CoroutineScope) -> DeviceChanges, parent: CoroutineScope, extras: () -> LiveReadings.Extras? = { null }) {
        /** Everything this battery runs (its change queue, its readings); cancelled when it's removed. */
        private val job = SupervisorJob(parent.coroutineContext[Job])
        private val scope = CoroutineScope(parent.coroutineContext + job)
        val changes: DeviceChanges = changesOf(scope)

        private val _record = MutableStateFlow(record)
        val record: StateFlow<HubDevice> = _record.asStateFlow()

        private val rate = EnergyRate()

        /** The newest status and how long until the battery stops on its own; the same estimate as the app's. */
        val reading: StateFlow<Reading?> = device.status
            .map { status ->
                status?.let {
                    val dod = device.capabilities.value.setting(SettingId.DepthOfDischarge)?.value?.value as? Int
                    Reading(it, TimeLeft.of(it, dod, rate), dod?.let { usable -> 100 - usable }, extras)
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

        internal fun update(record: HubDevice) {
            _record.value = record
        }

        internal fun close() {
            job.cancel()
            device.close()
        }
    }

    /**
     * A status with what goes with it: time left, the reserve (100 − usable capacity) and the hub's extras,
     * read when asked for since the hub polls on its own.
     */
    data class Reading(val status: BatteryStatus, val timeLeft: TimeLeft?, val reservePercent: Int? = null, val extras: () -> LiveReadings.Extras? = { null })

    private val _devices = MutableStateFlow<Map<String, Hosted>>(emptyMap())
    /** By device id (the Bluetooth MAC without separators for Marstek). */
    val devices: StateFlow<Map<String, Hosted>> = _devices.asStateFlow()

    private val environment = DriverEnvironment(
        scope = scope,
        ble = null,
        network = object : LocalNetwork {
            override fun localIpv4(): String? = null
            override fun prefixLength(): Int? = null
        },
        log = { log("driver: $it") },
        mqtt = relay,
        untested = MutableStateFlow(untested),
    )

    /** A listing and a removal never interleave, so a battery just removed isn't hosted again. */
    private val records = Mutex()

    fun start() {
        scope.launch {
            while (isActive) {
                refresh()
                delay(REFRESH_MILLIS)
            }
        }
    }

    /** Takes over the hub's records as they are now: new batteries, new names, and ones removed elsewhere. */
    suspend fun refresh() = records.withLock {
        runCatching { batteries() }
            .onSuccess { known -> refreshRecords(known) }
            .onFailure { log("hub: listing batteries for the API failed: $it") }
    }

    private fun refreshRecords(known: List<HubDevice>) {
        val gone = _devices.value - known.map { it.id }.toSet()
        _devices.update { it - gone.keys }
        gone.values.forEach { it.close() }
        known.forEach { battery -> _devices.value[battery.id]?.update(battery) ?: open(battery) }
    }

    /** Renames a battery in the hub's records; false when it isn't hosted here. */
    suspend fun rename(id: String, name: String): Boolean {
        val hosted = _devices.value[id] ?: return false
        if (!renameRecord(id, name)) return false
        hosted.update(hosted.record.value.copy(name = name))
        log("hub: ${id} is now called $name")
        return true
    }

    /**
     * Removes a battery: the hub forgets it and its history, and it is no longer controlled here (its
     * change queue stops with it). The battery itself is not touched.
     */
    suspend fun forget(id: String): Boolean = records.withLock {
        val hosted = _devices.value[id] ?: return@withLock false
        if (!forgetRecord(id)) return@withLock false
        _devices.update { it - id }
        hosted.close()
        log("hub: ${hosted.record.value.name} removed")
        true
    }

    private fun open(battery: HubDevice) {
        val identity = driver.identityOf(battery) ?: return
        // MQTT only: without an address the driver never touches the local API.
        val device = driver.open(identity.copy(addresses = identity.addresses.copy(host = null, port = null)), environment)
        _devices.update { it + (identity.id to Hosted(battery, device, { own -> DeviceChanges(device.capabilities, own) }, scope) { readings?.get(identity.id) }) }
        log("hub: ${battery.name} can be controlled through the API")
    }

    private companion object {
        const val REFRESH_MILLIS = 60_000L
    }
}
