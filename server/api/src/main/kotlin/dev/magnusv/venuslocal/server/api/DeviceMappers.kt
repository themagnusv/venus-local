package dev.magnusv.venuslocal.server.api

import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.device.status.TimeLeft
import dev.magnusv.venuslocal.core.hubapi.DeviceDetailsDto
import dev.magnusv.venuslocal.core.hubapi.AlertDto
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.core.hubapi.FirmwarePartDto
import dev.magnusv.venuslocal.core.hubapi.TimeLeftDto
import dev.magnusv.venuslocal.core.device.capability.FactoryReset
import dev.magnusv.venuslocal.core.device.capability.PassiveControl
import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.ChangeSubject
import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.Setting
import dev.magnusv.venuslocal.core.device.setting.SettingUnit
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.core.hubapi.DeviceInfoDto
import dev.magnusv.venuslocal.core.hubapi.RangeDto
import dev.magnusv.venuslocal.core.hubapi.ScheduleDto
import dev.magnusv.venuslocal.core.hubapi.SettingDto
import dev.magnusv.venuslocal.core.hubapi.StatusDto
import dev.magnusv.venuslocal.core.hubapi.toDto
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.ScheduleLimits
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.server.hub.devices.DeviceHost
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal fun DeviceHost.Hosted.toInfo(): DeviceInfoDto {
    val caps = device.capabilities.value
    val record = record.value
    return DeviceInfoDto(
        id = device.identity.id,
        name = record.name,
        model = record.model,
        firmware = controlFirmware() ?: record.firmware?.toString(),
        online = device.online.value,
        status = reading.value?.toDto(),
        modes = caps.get<WorkModeControl>()?.supported.orEmpty().map { it.name },
        features = caps.features(),
    )
}

/** The Control firmware the battery reports, when its details are known. */
private fun DeviceHost.Hosted.controlFirmware(): String? =
    device.capabilities.value.get<DeviceDetails>()?.firmware?.value?.components?.firstOrNull { it.name == "Control" }?.version

internal fun DeviceHost.Hosted.toDetails(): DeviceDetailsDto {
    val details = device.capabilities.value.get<DeviceDetails>()
    val record = record.value
    // The battery's own details win over what the hub recorded.
    val properties = buildMap {
        record.host?.let { put("IpAddress", it) }
        device.identity.addresses.bluetooth?.let { put("BluetoothAddress", it) }
        putAll(details?.properties?.value.orEmpty().mapKeys { it.key.name })
    }
    return DeviceDetailsDto(
        id = device.identity.id,
        name = record.name,
        model = record.model,
        firmware = details?.firmware?.value?.components?.map { FirmwarePartDto(it.name, it.version) }
            ?: listOfNotNull(record.firmware?.let { FirmwarePartDto("Control", it.toString()) }),
        properties = properties,
        lastSeen = (reading.value?.status?.timestamp ?: record.lastSeen)?.toString(),
    )
}

internal fun DeviceHost.Reading.toDto(): StatusDto {
    val extras = extras()
    return status.toDto().copy(
        timeLeft = timeLeft?.toDto(),
        reservePercent = reservePercent,
        temperatureC = status.temperatureCelsius ?: extras?.temperatureC,
        wifiRssi = extras?.wifiRssi,
    )
}

private fun TimeLeft.toDto() = when (this) {
    is TimeLeft.UntilReserve -> TimeLeftDto("untilReserve", TimeLeft.rounded(duration).toMinutes().toInt(), reservePercent)
    is TimeLeft.AtReserve -> TimeLeftDto("atReserve", reservePercent = reservePercent)
    is TimeLeft.UntilFull -> TimeLeftDto("untilFull", TimeLeft.rounded(duration).toMinutes().toInt())
}

private fun Capabilities.features() = listOfNotNull(
    "schedule".takeIf { has<ScheduleControl>() },
    "clock".takeIf { has<ClockControl>() },
    "timedRun".takeIf { has<PassiveControl>() },
    "factoryReset".takeIf { has<FactoryReset>() },
)

internal fun BatteryStatus.toDto() = StatusDto(
    ts = timestamp.toString(),
    soc = stateOfCharge,
    activity = activity?.name,
    storedWh = storedEnergy?.wattHours,
    capacityWh = capacity?.wattHours,
    batteryW = batteryPower?.watts,
    gridW = gridPower?.watts,
    backupW = backupPower?.watts,
    solarW = solarPower?.watts,
    temperatureC = temperatureCelsius,
    mode = workMode?.name,
    chargedTodayWh = energy?.chargedToday?.wattHours,
    dischargedTodayWh = energy?.dischargedToday?.wattHours,
    chargedTotalWh = energy?.chargedTotal?.wattHours,
    dischargedTotalWh = energy?.dischargedTotal?.wattHours,
)

internal fun Setting<*>.toDto(pending: Any?) = SettingDto(
    id = id.name,
    title = title,
    kind = when (this) {
        is ToggleSetting -> "toggle"
        is NumberSetting -> "number"
        is ChoiceSetting -> "choice"
    },
    value = value.value.toJson(),
    pending = pending.toJson(),
    readable = readable,
    unit = when (this) {
        is NumberSetting -> unit.symbol()
        is ChoiceSetting -> unit.symbol()
        is ToggleSetting -> null
    },
    min = (this as? NumberSetting)?.range?.first,
    max = (this as? NumberSetting)?.range?.last,
    step = (this as? NumberSetting)?.step,
    options = (this as? ChoiceSetting)?.options,
)

private fun SettingUnit.symbol() = when (this) {
    SettingUnit.Watts -> "W"
    SettingUnit.Percent -> "%"
    SettingUnit.None -> null
}

private fun Any?.toJson(): JsonPrimitive? = when (this) {
    is Boolean -> JsonPrimitive(this)
    is Int -> JsonPrimitive(this)
    else -> null
}

/** The change that sets [setting] to [value]; fails when the value doesn't fit the setting's kind. */
internal fun changeFor(setting: Setting<*>, value: JsonPrimitive): Change = when (setting) {
    is ToggleSetting -> Change.SetToggle(setting.id, requireNotNull(value.booleanOrNull) { "value: true or false expected" })
    is NumberSetting, is ChoiceSetting -> Change.SetNumber(setting.id, requireNotNull(value.intOrNull) { "value: a whole number expected" })
}

internal fun scheduleDto(rules: List<ScheduleRule>, limits: ScheduleLimits) = ScheduleDto(
    rules = rules.sortedBy { it.slot }.map { it.toDto() },
    maxRules = limits.maxRules,
    chargePowerW = RangeDto(limits.chargePower.first, limits.chargePower.last),
    dischargePowerW = RangeDto(limits.dischargePower.first, limits.dischargePower.last),
    powerStepW = limits.powerStep,
    actions = limits.actions.sortedBy { it.ordinal }.map { it.name },
)

/** How a change is named in events: `setting:LedLight`, `mode`, `rule:3`, `timedRun`, `clock`, ... */
internal fun ChangeSubject.label(): String = when (this) {
    ChangeSubject.Mode -> "mode"
    is ChangeSubject.Value -> "setting:${setting.name}"
    is ChangeSubject.Rule -> "rule:$slot"
    ChangeSubject.TimedRun -> "timedRun"
    ChangeSubject.Clock -> "clock"
    ChangeSubject.Reset -> "factoryReset"
    ChangeSubject.Firmware -> "firmware"
}

internal fun Alert.toDto() = AlertDto(deviceId, deviceName, kind.name, severity.name.lowercase(), title, message, at.toString(), params)
