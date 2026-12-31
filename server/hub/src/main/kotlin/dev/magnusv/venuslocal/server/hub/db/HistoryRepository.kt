package dev.magnusv.venuslocal.server.hub.db

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** One stored reading. Powers in W; see V1__history.sql for sign conventions. */
data class Sample(
    val deviceId: String,
    val ts: Instant,
    val soc: Int,
    val batteryW: Int? = null,
    val gridW: Int? = null,
    val backupW: Int? = null,
    val solarW: Int? = null,
    val mode: String? = null,
    val temperatureC: Double? = null,
    val wifiRssi: Int? = null,
    val chargedTotalWh: Long? = null,
    val dischargedTotalWh: Long? = null,
    /** What the battery was doing: a [dev.magnusv.venuslocal.core.model.BatteryActivity] name; null in rows before it was stored. */
    val activity: String? = null,
)

data class DeviceRow(
    val id: String,
    val name: String,
    val model: String,
    val host: String?,
    val firmware: Int?,
    val lastSeen: Instant?,
    val latest: Sample?,
)

/** Averages over one chart bucket. */
data class SamplePoint(
    val ts: Instant,
    val soc: Double?,
    val batteryW: Double?,
    val gridW: Double?,
    val backupW: Double?,
    val wifiRssi: Double?,
    val temperatureC: Double?,
)

/**
 * One BMS reading (`cd=14`), or averages over a chart bucket (per index for the lists; the codes are
 * the bucket's highest, so a nonzero one isn't averaged away).
 */
data class BmsSample(
    val deviceId: String,
    val ts: Instant,
    val voltageV: Double? = null,
    val currentA: Double? = null,
    val soc: Int? = null,
    val capacityWh: Int? = null,
    val chargeVoltageV: Double? = null,
    val bmsTempC: Double? = null,
    val mosfetTempC: Double? = null,
    val cellTempsC: List<Double> = emptyList(),
    val cellsMv: List<Int> = emptyList(),
    val errorCode: Int? = null,
    val warningCode: Int? = null,
)

/** Energy moved during one calendar bucket, in Wh. */
data class EnergyBucket(
    val start: Instant,
    /** Drawn from the grid (charging). */
    val gridInWh: Double,
    /** Delivered to the house/grid through the grid connection. */
    val gridOutWh: Double,
    /** Delivered through the backup socket. */
    val backupWh: Double,
)

enum class EnergyUnit { Hour, Day, Month, Year }

data class EventRow(
    val id: Long,
    val deviceId: String?,
    val ts: Instant,
    val kind: String,
    val severity: String,
    val title: String,
    val message: String,
    /** The values in the texts (`name`, `soc`, `minutes`); empty for events stored before they were kept. */
    val params: Map<String, String> = emptyMap(),
    /** The same on both of two servers; [id] is only this store's. */
    val uid: String? = null,
)

/** A reading where what the battery does changes, or the first after a gap in the data ([gapBefore]). */
data class ActivityRow(val ts: Instant, val activity: String?, val gapBefore: Boolean)

/**
 * Where the hub keeps batteries, readings, BMS readings and events. Two stores behave the same (one
 * contract test suite runs against both): [SqliteHistoryRepository], a file next to the logs and the
 * default, and [PostgresHistoryRepository] for TimescaleDB or PostgreSQL.
 */
interface HistoryRepository : AutoCloseable {
    /** Records a battery; for one already recorded, updates model, address and firmware but keeps its name. */
    fun upsertDevice(id: String, name: String, model: String, host: String?, firmware: Int?)

    /** Forgets a battery: its record, readings, BMS readings and events; false when there was none. */
    fun deleteDevice(id: String): Boolean

    /** False when there's no such device. */
    fun rename(id: String, name: String): Boolean

    /** What the store is, for the server page: `SQLite`, `PostgreSQL`. */
    val kind: String

    /** Space the history takes, in bytes; null when the store can't tell. */
    fun sizeBytes(): Long?

    /** Stores a reading (a second one with the same time is ignored) and moves the device's last-seen time on. */
    fun insertSample(s: Sample)

    /** Every device with its newest reading, by name. */
    fun devices(): List<DeviceRow>

    /** Readings between [from] and [to], averaged into at most [maxPoints] equal buckets. */
    fun samples(deviceId: String, from: Instant, to: Instant, maxPoints: Int): List<SamplePoint>

    fun insertBms(b: BmsSample)

    fun latestBms(deviceId: String): BmsSample?

    /** BMS readings between [from] and [to], averaged into at most [maxPoints] equal buckets like [samples]. */
    fun bms(deviceId: String, from: Instant, to: Instant, maxPoints: Int): List<BmsSample>

    /**
     * Energy per calendar [unit] in [zone], integrated from the power readings: each reading's power
     * counts until the next one, but never longer than [maxGap] (the hub or battery was down).
     */
    fun energy(
        deviceId: String, from: Instant, to: Instant, unit: EnergyUnit, zone: ZoneId,
        maxGap: Duration = Duration.ofMinutes(5),
    ): List<EnergyBucket>

    /**
     * The readings between [from] and [to] where the activity changes, the ones on either side of a gap
     * longer than [gap], and the newest: enough to draw grid outages without reading every row.
     */
    fun activityChanges(deviceId: String, from: Instant, to: Instant, gap: Duration = Duration.ofMinutes(5)): List<ActivityRow>

    fun firstSample(deviceId: String): Instant?

    fun insertEvent(deviceId: String?, ts: Instant, kind: String, severity: String, title: String, message: String, params: Map<String, String> = emptyMap())

    /** Newest first; from [from] on and only of [kinds] when given. */
    fun events(deviceId: String?, limit: Int, from: Instant? = null, kinds: Set<String>? = null): List<EventRow>

    /** Every battery, as the other of two servers takes it over. */
    fun syncDevices(): List<SyncDevice>

    /** Batteries removed here, and when. */
    fun removedDevices(): Map<String, Instant>

    /** At most [limit] readings from [from] on, oldest first. */
    fun samplesFrom(deviceId: String, from: Instant, limit: Int): List<Sample>

    fun bmsFrom(deviceId: String, from: Instant, limit: Int): List<BmsSample>

    /** At most [limit] events from [from] on, oldest first. */
    fun eventsFrom(from: Instant, limit: Int): List<EventRow>

    /** Merges the other server's rows, all or nothing; rows already here are skipped. */
    fun importRows(rows: SyncRows): ImportCount

    companion object {
        /**
         * Backup-socket power counts as delivered by the battery only while it discharges or runs the
         * socket off-grid; otherwise (UPS charging, standby, bypass) the grid feeds the socket through
         * it. Readings from before the activity was stored count as delivered, as they always did.
         */
        val DELIVERS_BACKUP = setOf("Discharging", "Backup")

        /** The store a JDBC URL names: `jdbc:sqlite:<file>` or `jdbc:postgresql://...`. */
        fun open(url: String, user: String, password: String): HistoryRepository =
            if (url.startsWith("jdbc:sqlite:")) SqliteHistoryRepository(url)
            else PostgresHistoryRepository(Database.connect(url, user, password))
    }
}
