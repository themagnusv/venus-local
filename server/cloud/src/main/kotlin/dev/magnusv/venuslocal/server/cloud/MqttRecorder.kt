package dev.magnusv.venuslocal.server.cloud

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import kotlin.concurrent.thread

/**
 * Listens on the local stand-in broker and writes every message the battery and its clients exchange
 * into the telemetry log, next to the HTTP calls, so one timeline shows what the battery sent and when.
 *
 * Every message is also handed to [onMessage] (the [MqttGateway], which talks to the batteries
 * through [publish]). [messageLine] prints each message: a preview for the console, plus the whole
 * line for whoever keeps it (the live log on the phone shows complete messages).
 */
class MqttRecorder(
    private val brokerUrl: String,
    private val telemetry: TelemetryLog,
    private val console: (String) -> Unit,
    private val onMessage: (topic: String, text: String) -> Unit = { _, _ -> },
    private val messageLine: (preview: String, full: String) -> Unit = { preview, _ -> console(preview) },
) {
    private val client = MqttClient(brokerUrl, "venus-local-recorder", MemoryPersistence())

    /** Sends to the broker; fails while it isn't connected. */
    fun publish(topic: String, payload: String) {
        check(client.isConnected) { "not connected to the broker" }
        client.publish(topic, payload.toByteArray(), 0, false)
    }

    fun start() {
        client.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String) {
                client.subscribe(arrayOf("#", BROKER_LOG), intArrayOf(0, 0))
                console("mqtt   recording all topics on $serverURI${if (reconnect) " (reconnected)" else ""}")
            }

            override fun connectionLost(cause: Throwable?) {
                console("mqtt   recorder lost the broker: ${cause?.message}")
            }

            override fun messageArrived(topic: String, message: MqttMessage) {
                if (topic.startsWith("\$SYS/")) {
                    val line = message.payload.toString(Charsets.UTF_8)
                    if (!isHealthCheck(line)) telemetry.record("mqtt-log", "broker", null, mapOf("level" to topic.substringAfterLast('/'), "line" to line))
                    return
                }
                val (encoding, text) = payloadText(message.payload)
                telemetry.record("mqtt-msg", "broker", null, mapOf("topic" to topic, "encoding" to encoding, "payload" to text, "retained" to message.isRetained.toString()))
                messageLine("mqtt   $topic ${text.take(PREVIEW)}", "mqtt   $topic $text")
                if (encoding == "utf8") onMessage(topic, text)
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
        })
        val options = MqttConnectOptions().apply {
            isAutomaticReconnect = true
            isCleanSession = true
            connectionTimeout = 10
            keepAliveInterval = 60
        }
        thread(name = "mqtt-recorder", isDaemon = true) {
            // The broker may start after us; keep trying until the first connect, then Paho reconnects itself.
            while (!client.isConnected) {
                try {
                    client.connect(options)
                } catch (e: Exception) {
                    Thread.sleep(RETRY_MILLIS)
                }
            }
        }
    }

    companion object {
        private const val RETRY_MILLIS = 10_000L
        private const val PREVIEW = 160
        /** The broker's own log: connects, drops and their reasons. */
        private const val BROKER_LOG = "\$SYS/broker/log/#"

        /** The container health check connects every few seconds from inside; not worth keeping. */
        fun isHealthCheck(line: String): Boolean = "127.0.0.1" in line || HEALTH_CLIENT.containsMatchIn(line)
        private val HEALTH_CLIENT = Regex("""Client auto-[0-9A-F-]+ (disconnected|closed)""")

        /** Text when the payload is printable UTF-8, otherwise hex, so binary frames survive the JSON log. */
        fun payloadText(bytes: ByteArray): Pair<String, String> {
            val text = bytes.toString(Charsets.UTF_8)
            val printable = text.all { it == '\n' || it == '\r' || it == '\t' || (it >= ' ' && it != '�') }
            return if (printable) "utf8" to text else "hex" to bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
