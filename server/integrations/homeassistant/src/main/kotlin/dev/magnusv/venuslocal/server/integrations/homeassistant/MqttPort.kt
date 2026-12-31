package dev.magnusv.venuslocal.server.integrations.homeassistant

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.MqttTopic
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** The MQTT connection the bridge needs; a fake in tests. */
internal interface MqttPort {
    /** Connects (and keeps reconnecting); [onConnected] runs after every (re)connection. */
    fun connect(will: Pair<String, String>, onConnected: () -> Unit)

    /** Retained. Dropped while disconnected: everything is sent again on reconnect. */
    fun publish(topic: String, payload: String)

    fun subscribe(filter: String, handler: (topic: String, payload: String) -> Unit)

    fun close()
}

/** [MqttPort] over Eclipse Paho, with automatic reconnects. */
internal class PahoPort(
    private val url: String,
    private val user: String?,
    private val password: String?,
    private val log: (String) -> Unit,
    /** How the connection is doing, for the server page. */
    private val report: (ok: Boolean, text: String) -> Unit = { _, _ -> },
) : MqttPort {
    private val client = MqttClient(url, "venus-local-${System.currentTimeMillis().toString(36)}", MemoryPersistence())
        // A half-open connection must not hold a publish (or a close, inside a restart) forever.
        .apply { timeToWait = 11_000 } // longer than the 10 s connect timeout

    /** Closed for good: the first connection attempts stop too. */
    @Volatile private var closed = false

    val connected: Boolean get() = !closed && client.isConnected

    /** Why the last connection attempt failed, for a test that gives up waiting. */
    @Volatile var problem: String? = null
        private set

    /** The will, published by hand when closed on purpose (a clean disconnect doesn't send it). */
    @Volatile private var will: Pair<String, String>? = null
    private val handlers = CopyOnWriteArrayList<Pair<String, (String, String) -> Unit>>()

    /**
     * Callbacks run here, not on Paho's thread: publishing from there blocks the acknowledgements it
     * waits for, and a burst (every discovery config at once) ends in a lost connection.
     */
    private val callbacks = Executors.newSingleThreadExecutor { Thread(it, "homeassistant-mqtt").apply { isDaemon = true } }

    override fun connect(will: Pair<String, String>, onConnected: () -> Unit) {
        this.will = will
        client.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String) {
                // Closed while connecting: this connection isn't wanted any more. Paho forbids
                // disconnecting on its own callback thread, so it goes on another one.
                if (closed) {
                    Thread({ shutDown() }, "homeassistant-close").apply { isDaemon = true }.start()
                    return
                }
                problem = null
                log("homeassistant: connected to $serverURI")
                report(true, "Connected to $serverURI")
                callbacks.execute {
                    handlers.forEach { (filter, _) -> runCatching { client.subscribe(filter, 1) } }
                    onConnected()
                }
            }

            override fun connectionLost(cause: Throwable?) {
                if (closed) return
                problem = cause?.message
                log("homeassistant: connection lost: ${cause?.message}")
                report(false, "Connection to $url lost (${cause?.message}); reconnecting")
            }

            override fun messageArrived(topic: String, message: MqttMessage) {
                val payload = message.payload.decodeToString()
                callbacks.execute {
                    handlers.filter { (filter, _) -> MqttTopic.isMatched(filter, topic) }.forEach { (_, handle) -> handle(topic, payload) }
                }
            }

            override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
        })
        val options = MqttConnectOptions().apply {
            isAutomaticReconnect = true
            isCleanSession = true
            connectionTimeout = 10
            keepAliveInterval = 30
            // A battery announces ~25 entities at once, more with several batteries.
            maxInflight = 1000
            this@PahoPort.user?.let { userName = it }
            this@PahoPort.password?.let { setPassword(it.toCharArray()) }
            setWill(will.first, will.second.toByteArray(), 1, true)
        }
        // The first attempt may fail (broker not up yet); keep trying in the background like the reconnects do.
        Thread({
            while (!closed && !client.isConnected) {
                runCatching { client.connect(options) }
                    .onFailure {
                        if (closed) return@Thread
                        problem = it.message
                        log("homeassistant: can't connect to $url: ${it.message}; retrying in 30 s")
                        report(false, "Can't connect to $url: ${it.message}")
                        runCatching { Thread.sleep(30_000) }
                    }
            }
        }, "homeassistant-connect").apply { isDaemon = true }.start()
    }

    override fun publish(topic: String, payload: String) {
        if (closed || !client.isConnected) return
        runCatching { client.publish(topic, payload.toByteArray(), 1, true) }
            .onFailure { log("homeassistant: publishing $topic failed: ${it.message}") }
    }

    override fun subscribe(filter: String, handler: (topic: String, payload: String) -> Unit) {
        handlers += filter to handler
        if (client.isConnected) runCatching { client.subscribe(filter, 1) }
    }

    /** Stopped on purpose: Home Assistant is told it's offline (the will), then the connection goes. */
    override fun close() {
        closed = true
        will?.let { (topic, payload) -> if (client.isConnected) runCatching { client.publish(topic, payload.toByteArray(), 1, true) } }
        shutDown()
    }

    private fun shutDown() {
        // Bounded: this can run inside a restart, which shouldn't wait on a slow broker.
        runCatching { client.disconnect(1_000) }
        runCatching { client.close() }
        callbacks.shutdown()
    }
}
