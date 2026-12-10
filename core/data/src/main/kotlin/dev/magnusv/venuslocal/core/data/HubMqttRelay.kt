package dev.magnusv.venuslocal.core.data

import dev.magnusv.venuslocal.core.device.driver.MqttReading
import dev.magnusv.venuslocal.core.device.driver.HubDevice
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import dev.magnusv.venuslocal.core.device.driver.MqttReply
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubException
import dev.magnusv.venuslocal.core.hubapi.MqttStatusDto
import dev.magnusv.venuslocal.core.hubapi.client
import java.time.Instant

/** Reaches batteries through the configured home hub's MQTT broker; nothing while no hub is set up. */
class HubMqttRelay(private val hub: HubConnection) : MqttRelay {
    override suspend fun status(deviceKey: String): MqttReading? =
        hub.client()?.mqttStatus(deviceKey)?.toReading()

    override suspend fun send(deviceKey: String, payload: String): MqttReply {
        val client = hub.client() ?: throw HubException("No home server set up")
        val reply = client.mqttCommand(deviceKey, payload)
        return MqttReply(reply.answer, reply.status?.toReading())
    }

    override suspend fun devices(): List<HubDevice> = hub.client()?.devices().orEmpty().map { d ->
        HubDevice(d.id, d.name, d.model, d.host, d.firmware, d.lastSeen?.let { runCatching { Instant.parse(it) }.getOrNull() })
    }

    private fun MqttStatusDto.toReading() =
        MqttReading(payload, runCatching { Instant.parse(at) }.getOrElse { Instant.now() }, online)
}
