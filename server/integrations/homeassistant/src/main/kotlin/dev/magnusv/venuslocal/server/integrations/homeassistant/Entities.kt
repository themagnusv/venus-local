package dev.magnusv.venuslocal.server.integrations.homeassistant

import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.Setting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingUnit
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.server.integration.Battery
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** One Home Assistant entity: where its discovery config goes, and the config. */
internal data class Entity(val component: String, val objectId: String, val config: JsonObject)

/** Every MQTT topic the bridge uses. */
internal class Topics(val base: String, val discovery: String) {
    val bridge = "$base/bridge"
    fun availability(id: String) = "$base/$id/availability"
    fun status(id: String) = "$base/$id/status"
    fun setting(id: String, setting: String) = "$base/$id/setting/$setting"
    fun settingSet(id: String, setting: String) = "$base/$id/setting/$setting/set"
    fun mode(id: String) = "$base/$id/mode"
    fun modeSet(id: String) = "$base/$id/mode/set"
    fun clockSync(id: String) = "$base/$id/clock/sync"
    fun config(entity: Entity, id: String) = "$discovery/${entity.component}/venus_local_$id/${entity.objectId}/config"
}

/**
 * Settings that cut power or the way back to the battery when switched off. Home Assistant has no
 * confirmation step and automations run unattended, so these are read-only unless HA_ALLOW_RISKY=1.
 */
internal val RISKY = setOf(SettingId.BackupPower, SettingId.Bluetooth, SettingId.LocalApi, SettingId.LocalApiPort)

/** English names for the well-known settings; others use the driver's title. */
private val NAMES = mapOf(
    SettingId.BackupPower to "Backup output",
    SettingId.LedLight to "LED light",
    SettingId.Bluetooth to "Bluetooth",
    SettingId.DepthOfDischarge to "Depth of discharge",
    SettingId.MaxChargePower to "Max charge power",
    SettingId.MaxDischargePower to "Max discharge power",
    SettingId.PowerClass to "Power class",
    SettingId.PeakShaving to "Peak shaving",
    SettingId.PeakShavingLimit to "Peak shaving limit",
    SettingId.GridTargetOffset to "Grid target offset",
    SettingId.SurplusFeedIn to "Surplus feed-in",
    SettingId.LocalApi to "Local API",
    SettingId.LocalApiPort to "Local API port",
    SettingId.UpsChargePower to "UPS charge power",
)

internal val MODE_NAMES = mapOf(
    WorkMode.SelfConsumption to "Self-consumption",
    WorkMode.AiOptimization to "AI optimisation",
    WorkMode.Manual to "Manual",
    WorkMode.Ups to "UPS",
    WorkMode.Passive to "Timed run",
)

internal fun Setting<*>.displayName() = NAMES[id] ?: title ?: id.name

/** What a setting's value looks like on its state topic. */
internal fun Setting<*>.stateText(value: Any?): String? = when (value) {
    null -> null
    is Boolean -> if (value) "ON" else "OFF"
    is Int -> if (this is ChoiceSetting) optionText(this, value) else value.toString()
    else -> value.toString()
}

internal fun optionText(setting: ChoiceSetting, option: Int): String =
    setting.label(option) ?: if (setting.unit == SettingUnit.Watts) "$option W" else option.toString()

/** The battery's entities for what it can do right now. */
internal fun entitiesOf(battery: Battery, caps: Capabilities, status: BatteryStatus?, topics: Topics, allowRisky: Boolean): List<Entity> {
    val id = battery.id
    fun common(objectId: String, name: String, block: JsonObjectBuilder.() -> Unit) = buildJsonObject {
        put("name", name)
        put("unique_id", "venus_local_${id}_$objectId")
        putJsonObject("device") {
            putJsonArray("identifiers") { add(kotlinx.serialization.json.JsonPrimitive("venus_local_$id")) }
            put("name", battery.name)
            put("manufacturer", "Marstek")
            put("model", battery.model)
            battery.firmware?.let { put("sw_version", it) }
        }
        putJsonArray("availability") {
            add(buildJsonObject { put("topic", topics.bridge) })
            add(buildJsonObject { put("topic", topics.availability(id)) })
        }
        put("availability_mode", "all")
        block()
    }

    val entities = mutableListOf<Entity>()
    fun sensor(key: String, name: String, unit: String? = null, deviceClass: String? = null, stateClass: String? = null, block: JsonObjectBuilder.() -> Unit = {}) {
        entities += Entity("sensor", key, common(key, name) {
            put("state_topic", topics.status(id))
            put("value_template", "{{ value_json.get('$key') }}")
            unit?.let { put("unit_of_measurement", it) }
            deviceClass?.let { put("device_class", it) }
            stateClass?.let { put("state_class", it) }
            block()
        })
    }
    sensor("soc", "Charge", "%", "battery", "measurement")
    sensor("storedWh", "Stored energy", "Wh", "energy_storage", "measurement")
    sensor("batteryW", "Battery power", "W", "power", "measurement")
    sensor("gridW", "Grid power", "W", "power", "measurement")
    sensor("backupW", "Backup power", "W", "power", "measurement")
    if (status?.solarPower != null) sensor("solarW", "Solar power", "W", "power", "measurement")
    if (status?.temperatureCelsius != null) sensor("temperatureC", "Temperature", "°C", "temperature", "measurement")
    sensor("activity", "Activity", deviceClass = "enum") {
        putJsonArray("options") { BatteryActivity.entries.forEach { add(kotlinx.serialization.json.JsonPrimitive(it.name)) } }
    }
    // Totals for the Energy dashboard (battery in / out); the day counters restart at midnight.
    sensor("chargedTotalWh", "Charged total", "Wh", "energy", "total_increasing")
    sensor("dischargedTotalWh", "Discharged total", "Wh", "energy", "total_increasing")
    sensor("chargedTodayWh", "Charged today", "Wh", "energy", "total_increasing")
    sensor("dischargedTodayWh", "Discharged today", "Wh", "energy", "total_increasing")

    caps.get<WorkModeControl>()?.let { modes ->
        entities += Entity("select", "mode", common("mode", "Mode") {
            put("state_topic", topics.mode(id))
            put("command_topic", topics.modeSet(id))
            putJsonArray("options") { modes.supported.forEach { add(kotlinx.serialization.json.JsonPrimitive(MODE_NAMES.getValue(it))) } }
            put("icon", "mdi:battery-sync")
        })
    }
    if (caps.has<ClockControl>()) {
        entities += Entity("button", "clock_sync", common("clock_sync", "Sync clock") {
            put("command_topic", topics.clockSync(id))
            put("entity_category", "config")
            put("icon", "mdi:clock-check-outline")
        })
    }

    for (setting in caps.settings) {
        val key = "setting_${setting.id.name}"
        val readOnly = setting.id in RISKY && !allowRisky
        val state = topics.setting(id, setting.id.name)
        val command = topics.settingSet(id, setting.id.name)
        entities += when (setting) {
            is ToggleSetting -> if (readOnly) {
                Entity("binary_sensor", key, common(key, setting.displayName()) { put("state_topic", state); put("entity_category", "diagnostic") })
            } else {
                Entity("switch", key, common(key, setting.displayName()) {
                    put("state_topic", state); put("command_topic", command); put("entity_category", "config")
                })
            }
            is NumberSetting -> if (readOnly) {
                Entity("sensor", key, common(key, setting.displayName()) { put("state_topic", state); put("entity_category", "diagnostic") })
            } else {
                Entity("number", key, common(key, setting.displayName()) {
                    put("state_topic", state); put("command_topic", command); put("entity_category", "config")
                    put("min", setting.range.first); put("max", setting.range.last); put("step", setting.step)
                    put("mode", "box")
                    setting.unit.symbol()?.let { put("unit_of_measurement", it) }
                })
            }
            is ChoiceSetting -> if (readOnly) {
                Entity("sensor", key, common(key, setting.displayName()) { put("state_topic", state); put("entity_category", "diagnostic") })
            } else {
                Entity("select", key, common(key, setting.displayName()) {
                    put("state_topic", state); put("command_topic", command); put("entity_category", "config")
                    putJsonArray("options") { setting.options.forEach { add(kotlinx.serialization.json.JsonPrimitive(optionText(setting, it))) } }
                })
            }
        }
    }
    return entities
}

private fun SettingUnit.symbol() = when (this) {
    SettingUnit.Watts -> "W"
    SettingUnit.Percent -> "%"
    SettingUnit.None -> null
}

/** The status topic's payload: one JSON object the sensors pick their values from. */
internal fun statusJson(status: BatteryStatus) = buildJsonObject {
    put("ts", status.timestamp.toString())
    put("soc", status.stateOfCharge)
    status.storedEnergy?.let { put("storedWh", it.wattHours) }
    status.batteryPower?.let { put("batteryW", it.watts) }
    status.gridPower?.let { put("gridW", it.watts) }
    status.backupPower?.let { put("backupW", it.watts) }
    status.solarPower?.let { put("solarW", it.watts) }
    status.temperatureCelsius?.let { put("temperatureC", it) }
    status.activity?.let { put("activity", it.name) }
    status.energy?.chargedTotal?.let { put("chargedTotalWh", it.wattHours) }
    status.energy?.dischargedTotal?.let { put("dischargedTotalWh", it.wattHours) }
    status.energy?.chargedToday?.let { put("chargedTodayWh", it.wattHours) }
    status.energy?.dischargedToday?.let { put("dischargedTodayWh", it.wattHours) }
}
