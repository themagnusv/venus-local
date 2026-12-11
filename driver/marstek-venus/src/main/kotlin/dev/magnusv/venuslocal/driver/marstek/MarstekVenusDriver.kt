package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.driver.DeviceDriver
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.FOUND_BY_HUB
import dev.magnusv.venuslocal.core.model.PROP_FOUND_BY
import dev.magnusv.venuslocal.core.device.driver.HubDevice
import dev.magnusv.venuslocal.driver.marstek.VenusDriverConstants.DEFAULT_PORT
import dev.magnusv.venuslocal.driver.marstek.VenusDriverConstants.DRIVER_ID
import dev.magnusv.venuslocal.driver.marstek.VenusDriverConstants.PROP_FIRMWARE
import dev.magnusv.venuslocal.driver.marstek.VenusDriverConstants.PROP_MODEL
import dev.magnusv.venuslocal.driver.marstek.openapi.DeviceDto
import dev.magnusv.venuslocal.driver.marstek.openapi.VenusOpenApi
import dev.magnusv.venuslocal.transport.udp.UdpJsonRpcClient
import dev.magnusv.venuslocal.transport.udp.UdpSweep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Marstek Venus family (E 3.0, A, D, E, C). */
class MarstekVenusDriver : DeviceDriver {
    override val id = DRIVER_ID
    override val displayName = "Marstek Venus"

    /**
     * Wi-Fi sweep of the local /24 plus a Bluetooth scan, run in parallel. A unit found on both is
     * reported once (Wi-Fi wins, since it carries the Bluetooth address too).
     */
    override fun discover(environment: DriverEnvironment): Flow<DeviceIdentity> = channelFlow {
        val seen = mutableSetOf<String>()
        fun offer(identity: DeviceIdentity) = synchronized(seen) { seen.add(identity.id) }

        // The home server records every battery it talks to: adding one from its list asks the battery
        // nothing. The local API sweep is only for setups without a server (one request per host, but
        // Control 148's local API is the fragile part of this firmware).
        val known = runCatching { environment.mqtt?.devices().orEmpty() }
            .onFailure { environment.log("Home server unreachable for discovery: $it") }
            .getOrDefault(emptyList())
            .mapNotNull { identityOf(it) }
        known.forEach { if (offer(it)) send(it) }
        val ip = if (known.isEmpty()) environment.network.localIpv4() else null
        if (ip != null) launch {
            val hosts = UdpSweep.hostsOf(ip, environment.network.prefixLength() ?: 24)
            UdpSweep.sweep(hosts, DEFAULT_PORT, DISCOVERY_REQUEST)
                .mapNotNull { reply ->
                    val result = reply.body["result"]?.jsonObject ?: return@mapNotNull null
                    identityOf(json.decodeFromJsonElement(DeviceDto.serializer(), result), reply.host, DEFAULT_PORT)
                }
                .catch { environment.log("Wi-Fi discovery failed: $it") }
                .collect { if (offer(it)) send(it) }
        }
        val ble = environment.ble
        if (ble != null) launch {
            withTimeoutOrNull(BLE_SCAN_MILLIS) {
                ble.scan(listOf("MST_"))
                    .catch { environment.log("Bluetooth discovery failed: $it") }
                    .collect { ad ->
                        val model = VenusModel.fromBleName(ad.name) ?: return@collect
                        val identity = DeviceIdentity(
                            id = ad.address.replace(":", "").lowercase(),
                            driverId = DRIVER_ID,
                            model = model.displayName,
                            name = "${model.displayName} ${ad.name.substringAfterLast('_')}",
                            addresses = DeviceAddresses(bluetooth = ad.address),
                            properties = mapOf(PROP_MODEL to model.name),
                        )
                        // Give the Wi-Fi sweep a head start so units on both report their IP.
                        delay(WIFI_HEAD_START_MILLIS)
                        if (offer(identity)) send(identity)
                    }
            }
        }
    }

    override suspend fun probe(host: String, environment: DriverEnvironment): DeviceIdentity? {
        val (address, port) = host.split(':').let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: DEFAULT_PORT) }
        val api = VenusOpenApi(UdpJsonRpcClient(address, port, attempts = 4))
        val device = runCatching { api.device() }.getOrNull() ?: return null
        return identityOf(device, address, port)
    }

    override fun open(identity: DeviceIdentity, environment: DriverEnvironment): Device {
        val model = identity.properties[PROP_MODEL]?.let { runCatching { VenusModel.valueOf(it) }.getOrNull() }
            ?: VenusModel.fromApiName(identity.model.replace(" ", ""))
            ?: VenusModel.entries.first { it.displayName == identity.model }
        return VenusDevice(identity, model, environment)
    }

    /** A battery from the hub's list. Its id is the Bluetooth MAC, which the hub's MQTT link is keyed on. */
    override fun identityOf(device: HubDevice): DeviceIdentity? {
        val model = VenusModel.fromApiName(device.model) ?: VenusModel.entries.firstOrNull { it.displayName == device.model } ?: return null
        val mac = device.id.lowercase().takeIf { it.length == 12 && it.all { c -> c.isDigit() || c in 'a'..'f' } } ?: return null
        return DeviceIdentity(
            id = mac,
            driverId = DRIVER_ID,
            model = model.displayName,
            name = device.name,
            addresses = DeviceAddresses(host = device.host, port = DEFAULT_PORT, bluetooth = mac.chunked(2).joinToString(":").uppercase()),
            properties = buildMap {
                put(PROP_MODEL, model.name)
                put(PROP_FOUND_BY, FOUND_BY_HUB)
                device.firmware?.let { put(PROP_FIRMWARE, it.toString()) }
            },
        )
    }

    private fun identityOf(dto: DeviceDto, host: String, port: Int): DeviceIdentity? {
        val model = dto.device?.let(VenusModel::fromApiName) ?: return null
        val bleMac = dto.bleMac?.lowercase()?.takeIf { it.length == 12 }
        val id = bleMac ?: dto.wifiMac?.lowercase() ?: host
        return DeviceIdentity(
            id = id,
            driverId = DRIVER_ID,
            model = model.displayName,
            name = "${model.displayName} ${id.takeLast(4)}",
            addresses = DeviceAddresses(
                host = dto.ip ?: host,
                port = port,
                bluetooth = bleMac?.chunked(2)?.joinToString(":")?.uppercase(),
            ),
            properties = buildMap {
                put(PROP_MODEL, model.name)
                dto.ver?.let { put(PROP_FIRMWARE, it.toString()) }
            },
        )
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        const val DISCOVERY_REQUEST = """{"id":0,"method":"Marstek.GetDevice","params":{"ble_mac":"0"}}"""
        const val BLE_SCAN_MILLIS = 8_000L
        const val WIFI_HEAD_START_MILLIS = 3_000L
    }
}
