package dev.magnusv.venuslocal.server.hub.api

import dev.magnusv.venuslocal.core.hubapi.BmsDto
import dev.magnusv.venuslocal.core.hubapi.DeviceDto
import dev.magnusv.venuslocal.core.hubapi.EnergyBucketDto
import dev.magnusv.venuslocal.core.hubapi.EnergyDto
import dev.magnusv.venuslocal.core.hubapi.EventDto
import dev.magnusv.venuslocal.core.hubapi.GridOutageDto
import dev.magnusv.venuslocal.core.hubapi.SampleDto
import dev.magnusv.venuslocal.core.hubapi.SamplePointDto
import dev.magnusv.venuslocal.server.hub.db.BmsSample
import dev.magnusv.venuslocal.server.hub.db.DeviceRow
import dev.magnusv.venuslocal.server.hub.db.EnergyBucket
import dev.magnusv.venuslocal.server.hub.db.EventRow
import dev.magnusv.venuslocal.server.hub.history.Outage
import dev.magnusv.venuslocal.server.hub.db.Sample
import dev.magnusv.venuslocal.server.hub.db.SamplePoint
import java.time.Instant
import kotlin.math.round
import kotlin.math.roundToLong

internal fun Sample.toDto() = SampleDto(ts.toString(), soc, batteryW, gridW, backupW, solarW, mode, temperatureC, wifiRssi)

internal fun DeviceRow.toDto() = DeviceDto(id, name, model, host, firmware, lastSeen?.toString(), latest?.toDto())

internal fun SamplePoint.toDto() = SamplePointDto(ts.toString(), soc, batteryW, gridW, backupW, wifiRssi, temperatureC)

// Stored as REAL, so 24.3 would come back as 24.299999237…
internal fun BmsSample.toDto() = BmsDto(
    ts = ts.toString(),
    voltageV = voltageV?.rounded(),
    currentA = currentA?.rounded(),
    soc = soc,
    capacityWh = capacityWh,
    chargeVoltageV = chargeVoltageV?.rounded(),
    bmsTempC = bmsTempC?.rounded(),
    mosfetTempC = mosfetTempC?.rounded(),
    cellTempsC = cellTempsC.map { it.rounded() },
    cellsMv = cellsMv,
    errorCode = errorCode,
    warningCode = warningCode,
)

private fun Double.rounded() = round(this * 1000) / 1000

internal fun EventRow.toDto() = EventDto(id, deviceId, ts.toString(), kind, severity, title, message, params)

internal fun Outage.toDto() = GridOutageDto(from.toString(), to?.toString(), toKnown)

internal fun energyDto(period: StatsPeriod, from: Instant, to: Instant, buckets: List<EnergyBucket>) = EnergyDto(
    period = period.name.lowercase(),
    from = from.toString(),
    to = to.toString(),
    gridInWh = buckets.sumOf { it.gridInWh }.roundToLong(),
    deliveredWh = buckets.sumOf { it.gridOutWh + it.backupWh }.roundToLong(),
    buckets = buckets.map { EnergyBucketDto(it.start.toString(), it.gridInWh.roundToLong(), it.gridOutWh.roundToLong(), it.backupWh.roundToLong()) },
)
