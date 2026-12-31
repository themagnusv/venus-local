package dev.magnusv.venuslocal.core.hubapi

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

// API v2: the batteries as their driver describes them, for the app, the web UI and other systems.
// Names of modes, actions, activities and days are the model's enum names (`SelfConsumption`, `MONDAY`).

/** A battery, what it's doing, and what can be done with it. */
@Serializable
data class DeviceInfoDto(
    val id: String,
    val name: String,
    val model: String,
    val firmware: String? = null,
    /** The battery answers over the hub's MQTT link. */
    val online: Boolean,
    val status: StatusDto? = null,
    /** Work modes this battery can be switched to. */
    val modes: List<String>,
    /** Optional abilities: `schedule`, `clock`, `timedRun`, `factoryReset`. */
    val features: List<String>,
)

@Serializable
data class StatusDto(
    val ts: String,
    val soc: Int,
    /** `Charging`, `Discharging`, `Idle`, ... */
    val activity: String? = null,
    val storedWh: Long? = null,
    val capacityWh: Long? = null,
    /** Cell side: + charging, − discharging. */
    val batteryW: Int? = null,
    /** Grid side: − charging, + delivering. */
    val gridW: Int? = null,
    val backupW: Int? = null,
    val solarW: Int? = null,
    val temperatureC: Double? = null,
    val mode: String? = null,
    val chargedTodayWh: Long? = null,
    val dischargedTodayWh: Long? = null,
    val chargedTotalWh: Long? = null,
    val dischargedTotalWh: Long? = null,
    /** How long until the battery stops on its own at its current rate; null while idle or in bypass. */
    val timeLeft: TimeLeftDto? = null,
    /** dBm, as the hub last read it. */
    val wifiRssi: Int? = null,
    /** What the battery keeps: 100 − its usable capacity. */
    val reservePercent: Int? = null,
)

/**
 * [kind]: `untilReserve` (discharging, [minutes] until the reserve of [reservePercent] % is reached),
 * `atReserve` (at the reserve already), `untilFull` (charging, [minutes] until full). Minutes are
 * rounded like the app shows them: to 5 below an hour, 10 below two, 15 above.
 */
@Serializable
data class TimeLeftDto(val kind: String, val minutes: Int? = null, val reservePercent: Int? = null)

/** What's known about a battery beyond its status: firmware parts, addresses, network. */
@Serializable
data class DeviceDetailsDto(
    val id: String,
    val name: String,
    val model: String,
    /** Each part with its version, e.g. Control 151, Battery (BMS) 114, Inverter 117, Communication 202512040647. */
    val firmware: List<FirmwarePartDto>,
    /** `SerialNumber`, `WifiNetwork`, `WifiSignal`, `IpAddress`, `BluetoothAddress`, `WifiMac`; only what's known. */
    val properties: Map<String, String>,
    /** When the hub last recorded a reading. */
    val lastSeen: String? = null,
)

@Serializable
data class FirmwarePartDto(val part: String, val version: String)

@Serializable
data class NameDto(val name: String)

/**
 * A setting with everything needed to show and change it. [kind] is `toggle` (value true/false),
 * `number` ([min]..[max] in [step]s) or `choice` (one of [options]).
 */
@Serializable
data class SettingDto(
    /** A well-known id (`DepthOfDischarge`, `LedLight`, ...) or one the driver defines. */
    val id: String,
    /** The driver's own name, for ids that aren't well-known. */
    val title: String? = null,
    val kind: String,
    val value: JsonPrimitive? = null,
    /** The value being applied while a change is waiting or running. */
    val pending: JsonPrimitive? = null,
    /** False when the battery can't report the value; [value] is then the last one sent. */
    val readable: Boolean,
    /** `W`, `%` or null. */
    val unit: String? = null,
    val min: Int? = null,
    val max: Int? = null,
    val step: Int? = null,
    val options: List<Int>? = null,
)

@Serializable
data class SettingValueDto(val value: JsonPrimitive)

@Serializable
data class ModeDto(val mode: String)

@Serializable
data class RuleDto(
    /** 0-based; [ScheduleDto.maxRules] slots. */
    val slot: Int,
    /** `HH:mm`. */
    val start: String,
    val end: String,
    val days: List<String>,
    /** `Charge`, `Discharge` or `SelfConsumption`. */
    val action: String,
    val powerW: Int,
    val enabled: Boolean,
)

@Serializable
data class ScheduleDto(
    val rules: List<RuleDto>,
    val maxRules: Int,
    val chargePowerW: RangeDto,
    val dischargePowerW: RangeDto,
    val powerStepW: Int,
    /** What a rule may do on this battery (Charge, Discharge, SelfConsumption). */
    val actions: List<String> = emptyList(),
)

@Serializable
data class RangeDto(val min: Int, val max: Int)

/** How a change ended. [error]: why it didn't apply. */
@Serializable
data class ChangeResultDto(val ok: Boolean, val error: String? = null)

/**
 * One message of `GET /api/v2/events` (Server-Sent Events, the SSE event name is [type]):
 * `status` (a new reading), `online` (the battery started or stopped answering), `setting` (a value
 * changed), `mode` (the work mode changed), `change` (a change finished, with [ok] / [error]), `alert`
 * (something the hub raised: low battery, offline, back, battery failure).
 */
@Serializable
data class DeviceEventDto(
    val type: String,
    /** Null for an alert the server can't tie to one battery. */
    val deviceId: String?,
    val ts: String,
    val status: StatusDto? = null,
    val online: Boolean? = null,
    val setting: SettingDto? = null,
    val mode: String? = null,
    /** For `change`: what was changed, e.g. `setting:LedLight`, `mode`, `rule:3`, `clock`. */
    val subject: String? = null,
    val ok: Boolean? = null,
    val error: String? = null,
    val alert: AlertDto? = null,
)

/**
 * Something the hub raised. [kind]: `LowBattery`, `BatteryRecovered`, `Offline`, `BackOnline`,
 * `BatteryFailure`; [severity]: `info` or `warning`. For an open condition [at] is when it started.
 */
@Serializable
data class AlertDto(
    val deviceId: String? = null,
    val deviceName: String? = null,
    val kind: String,
    val severity: String,
    val title: String,
    val message: String,
    val at: String,
    /** The values in the texts (`name`, `soc`, `minutes`), for a page that writes them in its own language. */
    val params: Map<String, String> = emptyMap(),
)

/** One finding of the setup check: [state] is `ok`, `warn`, `fail` or `off`; [detail] says what to do. */
@Serializable
data class SetupFindingDto(val id: String, val state: String, val title: String, val detail: String)

/** The server itself: version, uptime, what runs, where history goes, and when it was down. */
@Serializable
data class ServerInfoDto(
    /** The source commit of the image; `dev` for a local build. */
    val version: String,
    val startedAt: String,
    val zone: String,
    /** The stand-in cloud answers the batteries (CLOUD). */
    val cloud: Boolean,
    /** The MQTT broker is set up (the batteries' stand-in broker). */
    val broker: Boolean,
    /** `SQLite` or `PostgreSQL`. */
    val historyStore: String,
    val historyBytes: Long? = null,
    /** Everything in the data folder: logs, history file, backups, incidents. */
    val dataBytes: Long? = null,
    /** The raw logs alone (the hourly `cloud-*.jsonl` files, kept for LOG_KEEP_HOURS). */
    val logBytes: Long? = null,
    val availability: AvailabilityDto,
    /** The second server for the same batteries; null without one. */
    val peer: PeerDto? = null,
    /** The IP address that moves between two servers, when this one knows it. */
    val sharedAddress: String? = null,
)

/** The other of two servers, as this one sees it. */
@Serializable
data class PeerDto(
    val url: String,
    /** The batteries are on this server; false: on the other one. */
    val batteriesHere: Boolean,
    val reachable: Boolean,
    val lastContact: String? = null,
    val version: String? = null,
    /** Why it can't be reached. */
    val problem: String? = null,
    /** Its history is still being fetched. */
    val catchingUp: Boolean = false,
    /** How far its clock is ahead of this server's. */
    val clockAheadMillis: Long? = null,
)

/** Shares are 0..1 of the time since [recordedSince] at most. */
@Serializable
data class AvailabilityDto(
    val recordedSince: String,
    val last7Days: Double,
    val last30Days: Double,
    /** Newest first; at most 50. */
    val outages: List<OutageDto>,
)

/** The server was down from [from] to [to]; [clean]: stopped on purpose (restart, update), else power loss or crash. */
@Serializable
data class OutageDto(val from: String, val to: String, val seconds: Long, val clean: Boolean)

/**
 * One battery's (or one unknown caller's) traffic with this server. [deviceId] and [name] when the
 * caller is a battery the hub records; the rest from its calls.
 */
@Serializable
data class ActivityDto(
    val deviceId: String? = null,
    val name: String? = null,
    /** The caller's network address. */
    val address: String? = null,
    /** From its time request: its id at the vendor cloud, model code (`VNSE3-0`) and Control firmware. */
    val cloudId: String? = null,
    val modelCode: String? = null,
    val firmware: Int? = null,
    val lastTimeRequest: String? = null,
    val timeRequestEverySeconds: Long? = null,
    /** Telemetry uploads (firmware 150+) or the reporting call firmware 148 makes instead. */
    val lastUpload: String? = null,
    val uploadEverySeconds: Long? = null,
    /** The newest status the battery gave the broker, and whether it still answers. */
    val lastBrokerStatus: String? = null,
    val brokerOnline: Boolean? = null,
)

/**
 * An integration, built in or plugin. [ok] null while not configured or switched off; [enabled] false
 * when switched off in the web page; [fields] the settings it reads (none for a plugin that doesn't say).
 */
@Serializable
data class IntegrationStatusDto(
    val id: String,
    val configured: Boolean,
    val ok: Boolean? = null,
    val text: String,
    val since: String,
    val enabled: Boolean = true,
    val fields: List<IntegrationFieldDto> = emptyList(),
)

/**
 * One setting of an integration by its environment name. [locked]: set in `.env`; [set]: it has a
 * value; [value] for a non-secret one only (a secret is never sent back); [default] applies while it is empty.
 */
@Serializable
data class IntegrationFieldDto(
    val name: String,
    val secret: Boolean,
    val required: Boolean,
    val locked: Boolean,
    val set: Boolean,
    val value: String? = null,
    val default: String? = null,
)

/** Switches an integration on or off and stores its settings; a blank secret keeps the stored one, [clear] removes secrets by name. */
@Serializable
data class IntegrationChangeDto(val enabled: Boolean? = null, val values: Map<String, String> = emptyMap(), val clear: List<String> = emptyList())

@Serializable
data class IntegrationTestDto(val ok: Boolean, val text: String)

/**
 * [required]: the API needs a token or a signed-in browser; [signedIn]: this caller is in;
 * [canSetPassword]: the API is open and the first visitor may choose the web password;
 * [passwordSet]: a web password exists (it can be changed); [passwordLocked]: it is `WEB_PASSWORD`
 * from `.env`, so only `.env` changes it.
 */
@Serializable
data class SessionDto(
    val required: Boolean,
    val signedIn: Boolean,
    val canSetPassword: Boolean = false,
    val passwordSet: Boolean = false,
    val passwordLocked: Boolean = false,
)

/** A new web password, given with the current one. */
@Serializable
data class ChangePasswordDto(val current: String, val password: String)

/** The server's own settings the web page may change; [ServerSettingDto.locked] while `.env` sets it. */
@Serializable
data class ServerSettingsDto(val logKeepHours: ServerSettingDto)

@Serializable
data class ServerSettingDto(val value: Long, val locked: Boolean, val min: Long, val max: Long)

@Serializable
data class ServerSettingValueDto(val value: Long)

/** The web password chosen on the first visit (at least 8 characters). */
@Serializable
data class SetPasswordDto(val password: String)

/** The API token or the web password. */
@Serializable
data class SignInDto(val secret: String)
