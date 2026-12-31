package dev.magnusv.venuslocal.server.hub.peer

import dev.magnusv.venuslocal.server.hub.db.BmsSample
import dev.magnusv.venuslocal.server.hub.db.EventRow
import dev.magnusv.venuslocal.server.hub.db.Sample
import dev.magnusv.venuslocal.server.hub.db.SyncDevice
import kotlinx.serialization.Serializable
import java.time.Instant

// What two servers exchange, as JSON inside PeerSeal. Times are epoch milliseconds. A newer version may
// add fields (unknown ones are ignored); one that changes what these mean counts [PROTOCOL] up.

internal const val PROTOCOL = 1

/** "What do you have from here on?" Every server asks this of the other one, so catching up after an outage is nothing special. */
@Serializable
internal data class PeerRequest(
    /** Always sent, so it has no default. */
    val v: Int,
    /** Made up at each start; the same as one's own means PEER_URL points at this very server. */
    val server: String,
    /** Per battery: from when on readings are wanted; all of them for one not named. */
    val samplesFrom: Map<String, Long> = emptyMap(),
    val bmsFrom: Map<String, Long> = emptyMap(),
    val eventsFrom: Long = 0,
    /** What the asking server has, so only newer files are sent. */
    val files: List<FileMark> = emptyList(),
    /** Something changed on the asking server: ask it right away instead of at the next round. Nothing else is wanted. */
    val changed: Boolean = false,
)

@Serializable
internal data class PeerReply(
    val v: Int,
    val server: String,
    val version: String,
    val now: Long,
    /** How long ago a battery answered this server; null when none has since it started. */
    val answeredAgo: Long? = null,
    val topics: List<String> = emptyList(),
    val devices: List<DeviceRecord> = emptyList(),
    val removed: Map<String, Long> = emptyMap(),
    val samples: List<SampleRecord> = emptyList(),
    val bms: List<BmsRecord> = emptyList(),
    val events: List<EventRecord> = emptyList(),
    /** A page was full: ask again from its last row. */
    val more: Boolean = false,
    val files: List<FileContent> = emptyList(),
)

@Serializable
internal data class FileMark(val name: String, val at: Long, val hash: String)

/** [content] in Base64. */
@Serializable
internal data class FileContent(val name: String, val at: Long, val content: String)

@Serializable
internal data class DeviceRecord(
    val id: String, val name: String, val nameAt: Long? = null, val model: String, val host: String? = null, val firmware: Int? = null,
    val firstSeen: Long, val lastSeen: Long? = null,
)

@Serializable
internal data class SampleRecord(
    val d: String, val t: Long, val soc: Int, val battery: Int? = null, val grid: Int? = null, val backup: Int? = null, val solar: Int? = null,
    val mode: String? = null, val temp: Double? = null, val rssi: Int? = null, val inWh: Long? = null, val outWh: Long? = null, val act: String? = null,
)

@Serializable
internal data class BmsRecord(
    val d: String, val t: Long, val volt: Double? = null, val amp: Double? = null, val soc: Int? = null, val wh: Int? = null, val chargeVolt: Double? = null,
    val bmsTemp: Double? = null, val mosTemp: Double? = null, val cellTemps: List<Double> = emptyList(), val cellMv: List<Int> = emptyList(),
    val error: Int? = null, val warning: Int? = null,
)

@Serializable
internal data class EventRecord(
    val uid: String, val d: String? = null, val t: Long, val kind: String, val severity: String, val title: String, val message: String,
    val params: Map<String, String> = emptyMap(),
)

private fun at(millis: Long) = Instant.ofEpochMilli(millis)

internal fun SyncDevice.toRecord() = DeviceRecord(id, name, nameAt?.toEpochMilli(), model, host, firmware, firstSeen.toEpochMilli(), lastSeen?.toEpochMilli())
internal fun DeviceRecord.toRow() = SyncDevice(id, name, nameAt?.let(::at), model, host, firmware, at(firstSeen), lastSeen?.let(::at))

internal fun Sample.toRecord() = SampleRecord(
    deviceId, ts.toEpochMilli(), soc, batteryW, gridW, backupW, solarW, mode, temperatureC, wifiRssi, chargedTotalWh, dischargedTotalWh, activity,
)
internal fun SampleRecord.toRow() = Sample(d, at(t), soc, battery, grid, backup, solar, mode, temp, rssi, inWh, outWh, act)

internal fun BmsSample.toRecord() = BmsRecord(
    deviceId, ts.toEpochMilli(), voltageV, currentA, soc, capacityWh, chargeVoltageV, bmsTempC, mosfetTempC, cellTempsC, cellsMv, errorCode, warningCode,
)
internal fun BmsRecord.toRow() = BmsSample(d, at(t), volt, amp, soc, wh, chargeVolt, bmsTemp, mosTemp, cellTemps, cellMv, error, warning)

internal fun EventRow.toRecord() = EventRecord(uid!!, deviceId, ts.toEpochMilli(), kind, severity, title, message, params)
internal fun EventRecord.toRow() = EventRow(0, d, at(t), kind, severity, title, message, params, uid)
