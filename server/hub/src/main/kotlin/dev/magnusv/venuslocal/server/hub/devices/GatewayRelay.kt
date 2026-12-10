package dev.magnusv.venuslocal.server.hub.devices

import dev.magnusv.venuslocal.core.device.driver.MqttReading
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import dev.magnusv.venuslocal.core.device.driver.MqttReply
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * The driver's link to the batteries, in process: the gateway's copy of each status, and its one
 * request queue, the same the app reaches through `/api/v1/devices/{key}/mqtt`.
 */
class GatewayRelay(
    private val gateway: MqttGateway,
    /** How many batteries the hub knows; with one, the gateway pairs it without MQTT_IDS. */
    private val knownDevices: () -> Int,
    private val log: (String) -> Unit = {},
) : MqttRelay {
    override suspend fun status(deviceKey: String): MqttReading? =
        gateway.idFor(deviceKey, knownDevices())?.let(gateway::status)?.toReading()

    override suspend fun send(deviceKey: String, payload: String): MqttReply {
        val id = gateway.idFor(deviceKey, knownDevices()) ?: error("No MQTT link to $deviceKey")
        val reply = withContext(Dispatchers.IO) { gateway.command(id, payload) }
        log("hub: mqtt $deviceKey <- $payload -> ${reply.answer ?: "no answer"}")
        return MqttReply(reply.answer, reply.status?.toReading())
    }

    private fun MqttGateway.Status.toReading() = MqttReading(payload, Instant.ofEpochMilli(at), online)
}
