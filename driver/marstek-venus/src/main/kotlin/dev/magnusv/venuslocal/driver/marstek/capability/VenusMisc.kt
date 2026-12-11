package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.DetailKey
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.device.capability.FactoryReset
import dev.magnusv.venuslocal.core.device.capability.ResetKind
import dev.magnusv.venuslocal.core.model.FirmwareComponent
import dev.magnusv.venuslocal.core.model.FirmwareInfo
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.features.VenusFeatures
import dev.magnusv.venuslocal.driver.marstek.hm.DeviceInfo
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import java.time.LocalDateTime

internal class VenusDetails(private val ctx: VenusContext, private val cache: Cache? = null) : DeviceDetails {
    /** Remembers the last details so screens open complete instead of filling in row by row. */
    interface Cache {
        fun load(): Map<DetailKey, String>
        fun save(values: Map<DetailKey, String>)
    }

    private val _firmware = MutableStateFlow<FirmwareInfo?>(null)
    override val firmware: StateFlow<FirmwareInfo?> = _firmware.asStateFlow()

    private val _properties = MutableStateFlow(cache?.load().orEmpty() + (DetailKey.Model to ctx.model.displayName))
    override val properties: StateFlow<Map<DetailKey, String>> = _properties.asStateFlow()

    init {
        // Every MQTT status carries the firmware parts and the Wi-Fi network; nothing is asked for them.
        ctx.mqtt?.let { link -> ctx.scope.launch { link.status.filterNotNull().collect(::takeStatus) } }
    }

    private fun takeStatus(status: MqttStatus) {
        merge(DetailKey.WifiNetwork to status.wifiName, DetailKey.WifiSignal to status.wifiRssi?.let { "$it dBm" })
        // Bluetooth's list is the fuller one (it has the solar part); MQTT fills in until it arrives.
        if (_firmware.value == null || firmwareFromStatus) {
            firmwareFromStatus = true
            _firmware.value = FirmwareInfo(
                listOfNotNull(
                    status.controlVersion?.let { FirmwareComponent("Control", it.toString()) },
                    status.bmsVersion?.let { FirmwareComponent("Battery (BMS)", it.toString()) },
                    status.inverterVersion?.let { FirmwareComponent("Inverter", it.toString()) },
                    status.commModuleVersion?.let { FirmwareComponent("Communication", it) },
                ),
            )
        }
    }

    @Volatile private var firmwareFromStatus = false

    override suspend fun reload(): Result<Unit> = runCatching {
        // The hub's copy of the status; no request reaches the battery.
        ctx.mqtt?.takeIf { it.available.value }?.refresh()
        // Bluetooth only while a link is open; Wi-Fi alongside it is suspected to stall the controller.
        ctx.api?.takeIf { ctx.bluetooth?.session?.value == null }?.let { api ->
            // The battery skips requests during its cloud calls; a couple of retries covers that.
            retrying { api.device() }.onSuccess { d ->
                merge(DetailKey.WifiMac to d.wifiMac, DetailKey.BluetoothAddress to d.bleMac, DetailKey.IpAddress to d.ip)
                if (_firmware.value == null && d.ver != null) {
                    _firmware.value = FirmwareInfo(listOf(FirmwareComponent("Control", d.ver.toString())))
                }
            }
            retrying { api.wifi() }.onSuccess { w ->
                merge(DetailKey.WifiNetwork to w.ssid, DetailKey.WifiSignal to w.rssi?.let { "$it dBm" })
            }
        }
        val session = ctx.bluetooth?.session?.value
        if (session != null) {
            // No WIFI_INFO (0x08) or NETWORK_INFO (0x24) here: on Control 148, 0x08 goes mostly
            // unanswered and leaves the battery deaf for seconds (docs/ble-protocol.md §8).
            val info = DeviceInfo.parse(session.request(HmCommand.DEVICE_INFO))
            merge(DetailKey.SerialNumber to info["id"])
            info["dev_ver"]?.toIntOrNull()?.let(ctx.noteFirmware)
            firmwareFromStatus = false
            _firmware.value = FirmwareInfo(
                listOfNotNull(
                    info["dev_ver"]?.let { FirmwareComponent("Control", it) },
                    info["bms_ver"]?.let { FirmwareComponent("Battery (BMS)", it) },
                    info["inv_ver"]?.let { FirmwareComponent("Inverter", it) },
                    info["mppt_v"]?.let { FirmwareComponent("Solar (MPPT)", it) },
                    info["fc_ver"]?.let { FirmwareComponent("Communication", it) },
                ),
            )
        }
    }

    /** A Wi-Fi change confirmed over Bluetooth; shown at once, before the next refresh. */
    fun noteNetwork(ssid: String, ip: String?) = merge(DetailKey.WifiNetwork to ssid, DetailKey.IpAddress to ip)

    private fun merge(vararg pairs: Pair<DetailKey, String?>) {
        _properties.value = _properties.value + pairs.mapNotNull { (k, v) -> v?.takeIf { it.isNotBlank() }?.let { k to it } }
        cache?.save(_properties.value)
    }

    private suspend fun <T> retrying(block: suspend () -> T): Result<T> {
        repeat(RETRIES - 1) {
            runCatching { block() }.onSuccess { return Result.success(it) }
            delay(RETRY_DELAY_MILLIS)
        }
        return runCatching { block() }
    }

    private companion object {
        const val RETRIES = 3
        const val RETRY_DELAY_MILLIS = 4_000L
    }
}

internal class VenusClock(private val ctx: VenusContext) : ClockControl {
    override suspend fun setTime(time: LocalDateTime): Result<Unit> = runCatching {
        ctx.perform(VenusFeatures.Clock, time)
    }
}

internal class VenusFactoryReset(private val ctx: VenusContext) : FactoryReset {
    override val options = listOf(ResetKind.SettingsOnly, ResetKind.Everything)

    override suspend fun reset(kind: ResetKind): Result<Unit> = runCatching {
        val type = when (kind) {
            ResetKind.Everything -> 1
            ResetKind.SettingsOnly -> 2
        }
        ctx.perform(VenusFeatures.FactoryReset, type)
    }
}
