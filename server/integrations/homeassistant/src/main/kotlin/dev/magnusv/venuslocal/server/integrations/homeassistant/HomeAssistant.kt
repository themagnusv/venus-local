package dev.magnusv.venuslocal.server.integrations.homeassistant

import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.Setting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.server.integration.Battery
import dev.magnusv.venuslocal.server.integration.Field
import dev.magnusv.venuslocal.server.integration.Hub
import dev.magnusv.venuslocal.server.integration.Integration
import dev.magnusv.venuslocal.server.integration.IntegrationFactory
import dev.magnusv.venuslocal.server.integration.Settings
import dev.magnusv.venuslocal.server.integration.TestResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

/**
 * Home Assistant through MQTT discovery: each battery appears as a device with its readings, its
 * work mode, its settings and a clock sync button, using the broker Home Assistant already uses.
 *
 * - `HA_MQTT_URL`: the broker, e.g. `tcp://homeassistant.local:1883` (required)
 * - `HA_MQTT_USER`, `HA_MQTT_PASSWORD`: optional
 * - `HA_DISCOVERY_PREFIX`: `homeassistant` unless changed in Home Assistant
 * - `HA_TOPIC_PREFIX`: where states and commands go, `venus-local` by default
 * - `HA_ALLOW_RISKY`: 1 = backup output, Bluetooth and local API become switches too (see [RISKY])
 */
class HomeAssistantFactory : IntegrationFactory {
    override val id = "homeassistant"
    override val needsBatteries = true
    override val fields = listOf(
        Field("HA_MQTT_URL", required = true),
        Field("HA_MQTT_USER"),
        Field("HA_MQTT_PASSWORD", secret = true),
        Field("HA_DISCOVERY_PREFIX", default = "homeassistant"),
        Field("HA_TOPIC_PREFIX", default = "venus-local"),
        Field("HA_ALLOW_RISKY"),
    )

    override fun create(settings: Settings): Integration? {
        val url = settings["HA_MQTT_URL"]?.takeIf { it.isNotBlank() } ?: return null
        val topics = Topics(
            base = settings["HA_TOPIC_PREFIX"]?.takeIf { it.isNotBlank() } ?: "venus-local",
            discovery = settings["HA_DISCOVERY_PREFIX"]?.takeIf { it.isNotBlank() } ?: "homeassistant",
        )
        val allowRisky = settings["HA_ALLOW_RISKY"] == "1"
        return object : Integration {
            @Volatile private var port: PahoPort? = null

            override fun start(hub: Hub, scope: CoroutineScope) {
                val port = PahoPort(url, settings["HA_MQTT_USER"], settings["HA_MQTT_PASSWORD"], hub::log, hub::report).also { port = it }
                // Stopped (shutdown, or started again with new settings): the old connection goes too.
                scope.coroutineContext[Job]?.invokeOnCompletion { port.close() }
                HomeAssistantBridge(hub, port, topics, allowRisky, scope).start()
            }

            /** Right after a save it has just started again: it gets a moment to connect. */
            override suspend fun test(): TestResult {
                withTimeoutOrNull(12_000) { while (port?.connected != true) delay(250) }
                return if (port?.connected == true) TestResult(true, "Connected to $url")
                else TestResult(false, "Not connected to $url" + (port?.problem?.let { ": $it" } ?: ""))
            }
        }
    }
}

/** Keeps Home Assistant's view of every battery current, and turns its commands into changes. */
internal class HomeAssistantBridge(
    private val hub: Hub,
    private val port: MqttPort,
    private val topics: Topics,
    private val allowRisky: Boolean,
    private val scope: CoroutineScope,
) {
    /** Batteries already followed, by id, and the job that follows each. */
    private val followed = ConcurrentHashMap<String, Battery>()
    private val following = ConcurrentHashMap<String, Job>()

    /** Discovery topics announced per battery, so entities a battery no longer has can be removed. */
    private val announced = ConcurrentHashMap<String, Set<String>>()

    fun start() {
        port.subscribe("${topics.base}/+/setting/+/set") { topic, payload -> onSetting(topic, payload) }
        port.subscribe("${topics.base}/+/mode/set") { topic, payload -> onMode(topic, payload) }
        port.subscribe("${topics.base}/+/clock/sync") { topic, _ -> onClockSync(topic) }
        // Home Assistant announces its own restarts; it then wants every config and state again.
        port.subscribe("${topics.discovery}/status") { _, payload -> if (payload == "online") republish() }
        // The other of two servers was here before: its last word, sent when its broker gives it up, comes after this one's "online".
        port.subscribe(topics.bridge) { _, payload -> if (payload == "offline") port.publish(topics.bridge, "online") }
        port.connect(will = topics.bridge to "offline") {
            port.publish(topics.bridge, "online")
            republish()
        }
        scope.launch {
            hub.batteries.collect { batteries ->
                batteries.values.forEach { b -> if (followed.putIfAbsent(b.id, b) == null) following[b.id] = follow(b) }
                (followed.keys - batteries.keys).forEach(::unfollow)
            }
        }
    }

    /**
     * A battery removed from the hub: its entities leave Home Assistant and its retained states the
     * broker (empty retained messages), and commands for it are no longer taken.
     */
    private fun unfollow(id: String) {
        val battery = followed.remove(id)
        following.remove(id)?.cancel()
        synchronized(this) { announced.remove(id) }?.forEach { port.publish(it, "") }
        val states = listOf(topics.availability(id), topics.status(id), topics.mode(id)) +
            battery?.device?.capabilities?.value?.settings.orEmpty().map { topics.setting(id, it.id.name) }
        states.forEach { port.publish(it, "") }
        hub.log("homeassistant: battery $id removed from Home Assistant")
    }

    /** Announces [battery] and keeps its states current, until the returned job is cancelled. */
    private fun follow(battery: Battery): Job = scope.launch { followEach(battery) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun CoroutineScope.followEach(battery: Battery) {
        val device = battery.device
        launch {
            // Entities follow what the battery can do; also when the first status shows solar or temperature.
            merge(device.capabilities.map { }, device.status.map { (it?.solarPower != null) to (it?.temperatureCelsius != null) }.distinctUntilChanged().map { })
                .collect { announce(battery) }
        }
        launch { device.online.collect { port.publish(topics.availability(battery.id), if (it) "online" else "offline") } }
        launch {
            device.status.filterNotNull().distinctUntilChangedBy { it.timestamp }
                .collect { port.publish(topics.status(battery.id), statusJson(it).toString()) }
        }
        launch {
            device.status.mapNotNull { it?.workMode }.distinctUntilChanged()
                .collect { port.publish(topics.mode(battery.id), MODE_NAMES.getValue(it)) }
        }
        launch {
            device.capabilities.flatMapLatest { caps -> caps.settings.map { s -> s.value.map { v -> s to v } }.merge() }
                .collect { (setting, value) -> publishSetting(battery, setting, value) }
        }
    }

    /** One at a time: a capability change and a reconnect can both announce, and must not interleave. */
    @Synchronized
    private fun announce(battery: Battery) {
        // A battery removed meanwhile stays removed.
        if (followed[battery.id] !== battery) return
        val entities = entitiesOf(battery, battery.device.capabilities.value, battery.device.status.value, topics, allowRisky)
        val topicsNow = entities.associateBy { topics.config(it, battery.id) }
        (announced[battery.id].orEmpty() - topicsNow.keys).forEach { gone -> port.publish(gone, "") }
        topicsNow.forEach { (topic, entity) -> port.publish(topic, entity.config.toString()) }
        announced[battery.id] = topicsNow.keys
    }

    private fun publishSetting(battery: Battery, setting: Setting<*>, value: Any?) {
        setting.stateText(value)?.let { port.publish(topics.setting(battery.id, setting.id.name), it) }
    }

    /** Everything again, after a reconnect or a Home Assistant restart. */
    private fun republish() {
        followed.values.forEach { battery ->
            val device = battery.device
            announce(battery)
            port.publish(topics.availability(battery.id), if (device.online.value) "online" else "offline")
            device.status.value?.let { status ->
                port.publish(topics.status(battery.id), statusJson(status).toString())
                status.workMode?.let { port.publish(topics.mode(battery.id), MODE_NAMES.getValue(it)) }
            }
            device.capabilities.value.settings.forEach { publishSetting(battery, it, it.value.value) }
        }
    }

    private fun onSetting(topic: String, payload: String) {
        val parts = topic.removePrefix("${topics.base}/").split('/')
        val battery = followed[parts[0]] ?: return
        val setting = battery.device.capabilities.value.setting(SettingId(parts[2])) ?: return
        if (setting.id in RISKY && !allowRisky) return hub.log("homeassistant: ${setting.displayName()} is read-only (HA_ALLOW_RISKY=1 to allow it)")
        val change = runCatching { changeFor(setting, payload.trim()) }
            .getOrElse { return hub.log("homeassistant: ignored '$payload' for ${setting.displayName()}: ${it.message}") }
        apply(battery, change) { publishSetting(battery, setting, setting.value.value) }
    }

    private fun onMode(topic: String, payload: String) {
        val battery = followed[topic.removePrefix("${topics.base}/").substringBefore('/')] ?: return
        val mode = MODE_NAMES.entries.firstOrNull { it.value == payload.trim() }?.key
            ?: return hub.log("homeassistant: unknown mode '$payload'")
        apply(battery, Change.SelectMode(mode)) { battery.device.status.value?.workMode?.let { port.publish(topics.mode(battery.id), MODE_NAMES.getValue(it)) } }
    }

    private fun onClockSync(topic: String) {
        val battery = followed[topic.removePrefix("${topics.base}/").substringBefore('/')] ?: return
        apply(battery, Change.SetClock(LocalDateTime.now(hub.zone))) {}
    }

    /** Runs [change]; when it doesn't apply, [restore] puts Home Assistant's display back to the battery's value. */
    private fun apply(battery: Battery, change: Change, restore: () -> Unit) {
        hub.log("homeassistant: ${battery.name}: $change")
        scope.launch {
            battery.apply(change).onFailure { e ->
                hub.log("homeassistant: ${battery.name}: $change failed: ${e.message}")
                restore()
            }
        }
    }

    private fun changeFor(setting: Setting<*>, payload: String): Change = when (setting) {
        is ToggleSetting -> Change.SetToggle(setting.id, when (payload) {
            "ON" -> true
            "OFF" -> false
            else -> throw IllegalArgumentException("ON or OFF expected")
        })
        is NumberSetting -> Change.SetNumber(setting.id, payload.toDoubleOrNull()?.toInt() ?: throw IllegalArgumentException("a number expected"))
        is ChoiceSetting -> Change.SetNumber(
            setting.id,
            setting.options.firstOrNull { optionText(setting, it) == payload } ?: throw IllegalArgumentException("not one of the options"),
        )
    }
}
