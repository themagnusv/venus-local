package dev.magnusv.venuslocal.core.hubapi

import kotlinx.serialization.Serializable

// Wire format of the home hub API (server/README.md). Shared by the server and the app.

@Serializable
data class ErrorDto(val error: String)

@Serializable
data class HealthDto(
    val ok: Boolean,
    val zone: String,
    /** Identifies a Venus Local hub to network discovery; absent on other services and older hubs. */
    val service: String? = null,
    /** The second server's own address when there are two, so a search shows the pair as one. */
    val peer: String? = null,
)

@Serializable
data class SampleDto(
    val ts: String,
    val soc: Int,
    val batteryW: Int? = null,
    val gridW: Int? = null,
    val backupW: Int? = null,
    val solarW: Int? = null,
    val mode: String? = null,
    val temperatureC: Double? = null,
    val wifiRssi: Int? = null,
)

@Serializable
data class DeviceDto(
    val id: String,
    val name: String,
    val model: String,
    val host: String? = null,
    val firmware: Int? = null,
    val lastSeen: String? = null,
    val latest: SampleDto? = null,
)

@Serializable
data class SamplePointDto(
    val ts: String,
    val soc: Double? = null,
    val batteryW: Double? = null,
    val gridW: Double? = null,
    val backupW: Double? = null,
    val wifiRssi: Double? = null,
    val temperatureC: Double? = null,
)

@Serializable
data class EnergyBucketDto(val start: String, val gridInWh: Long, val gridOutWh: Long, val backupWh: Long)

@Serializable
data class EnergyDto(
    val period: String,
    val from: String,
    val to: String,
    /** Charged from the grid. */
    val gridInWh: Long,
    /** Delivered through the grid connection plus the backup socket. */
    val deliveredWh: Long,
    val buckets: List<EnergyBucketDto>,
)

/** A stored alert or battery failure; [params] are the values in its texts (`name`, `soc`, `minutes`). */
@Serializable
data class EventDto(
    val id: Long,
    val deviceId: String? = null,
    val ts: String,
    val kind: String,
    val severity: String,
    val title: String,
    val message: String,
    val params: Map<String, String> = emptyMap(),
)

/** A grid outage: no [to] while it goes on; [toKnown] false when the data stops at [to] before the grid came back. */
@Serializable
data class GridOutageDto(val from: String, val to: String? = null, val toKnown: Boolean)

/**
 * Fields of a device's configuration backup to bring in line with the battery, keyed as in the
 * backup itself (`wm`, `dv`, `nm.9`, …). See the server's BackupStore for what may be set.
 */
@Serializable
data class BackupUpdateDto(val fields: Map<String, String>)

/** [changed] were updated; [missing] aren't part of this device's backup. */
@Serializable
data class BackupUpdateResultDto(val changed: List<String>, val missing: List<String>)


/**
 * The battery's last status answer on the hub's MQTT broker (`cd=1,...` text as the battery sent it)
 * and when it came. [online] is false once the battery has stopped answering.
 */
@Serializable
data class MqttStatusDto(val payload: String, val at: String, val online: Boolean)

/** A battery failure the server noticed; [summary] is markdown. */
@Serializable
data class IncidentDto(val id: String, val summary: String)

/** One request for the battery, e.g. `cd=59,led=0`; see docs/mqtt-protocol.md. */
@Serializable
data class MqttCommandDto(val payload: String)

/**
 * [answer] is the battery's reply to the command, null when it didn't answer in time. [status] is a
 * status read right after it (null when that went unanswered), so the result can be checked.
 */
@Serializable
data class MqttReplyDto(val answer: String? = null, val status: MqttStatusDto? = null)

/**
 * One reading of the battery's BMS (`cd=14` over MQTT, docs/mqtt-protocol.md), in plain units. In
 * history the values are averages over the chart bucket. Lists are empty when the firmware leaves
 * them out.
 */
@Serializable
data class BmsDto(
    val ts: String,
    val voltageV: Double? = null,
    /** + charging, − discharging. */
    val currentA: Double? = null,
    val soc: Int? = null,
    val capacityWh: Int? = null,
    /** The voltage the BMS charges the pack up to. */
    val chargeVoltageV: Double? = null,
    /** `b_tem`. */
    val bmsTempC: Double? = null,
    /** `b_mot`: the power switches (MOSFETs). */
    val mosfetTempC: Double? = null,
    /** `b_tp1..4`: sensors on the cells. */
    val cellTempsC: List<Double> = emptyList(),
    /** `b_vo1..16`. */
    val cellsMv: List<Int> = emptyList(),
    val errorCode: Int? = null,
    val warningCode: Int? = null,
)

/** One line of the hub's live log; [source] is `mqtt`, `http`, `hub` or `other`. */
@Serializable
data class LogLineDto(val seq: Long, val ts: String, val source: String, val text: String)

/** Lines after the asked-for sequence number, oldest first; ask again with [next]. */
@Serializable
data class LogPageDto(val lines: List<LogLineDto>, val next: Long)
