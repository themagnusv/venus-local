package dev.magnusv.venuslocal.server.hub.db

import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.Types
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToInt

/**
 * History in one SQLite file: no database server to run, enough for a few batteries on a Raspberry Pi.
 * Times are stored as epoch milliseconds. SQLite has no time zones or arrays, so calendar buckets and
 * per-cell averages are worked out here; the results match [PostgresHistoryRepository]'s.
 */
class SqliteHistoryRepository(private val url: String) : HistoryRepository {
    /** One connection, used by one thread at a time: SQLite serialises writes anyway. */
    private val connection: Connection = DriverManager.getConnection(url).apply {
        createStatement().use { st ->
            st.execute("PRAGMA journal_mode = WAL")
            st.execute("PRAGMA busy_timeout = 5000")
            st.execute("PRAGMA foreign_keys = ON")
        }
        migrate(this)
    }

    private fun <T> db(block: (Connection) -> T): T = synchronized(connection) { block(connection) }

    override fun close() = synchronized(connection) { connection.close() }

    override val kind = "SQLite"

    /** The file and its write-ahead log. */
    override fun sizeBytes(): Long {
        val file = java.nio.file.Path.of(url.removePrefix("jdbc:sqlite:"))
        return listOf(file, file.resolveSibling("${file.fileName}-wal")).sumOf { runCatching { java.nio.file.Files.size(it) }.getOrDefault(0L) }
    }

    override fun upsertDevice(id: String, name: String, model: String, host: String?, firmware: Int?) = db { c ->
        c.prepareStatement(
            """
            INSERT INTO device (id, name, model, host, firmware, first_seen) VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET model = excluded.model,
                host = COALESCE(excluded.host, device.host), firmware = COALESCE(excluded.firmware, device.firmware)
            """.trimIndent(),
        ).use { st ->
            st.setString(1, id); st.setString(2, name); st.setString(3, model)
            st.setString(4, host); st.setNullableInt(5, firmware); st.setLong(6, System.currentTimeMillis())
            st.executeUpdate()
        }
        Unit
    }

    // Explicit deletes in one transaction, so nothing depends on each store's foreign keys being on
    // (they cascade, but an SQLite file opened elsewhere may have them off).
    override fun deleteDevice(id: String): Boolean = db { c ->
        c.autoCommit = false
        try {
            for (table in listOf("sample", "bms_sample", "event")) {
                c.prepareStatement("DELETE FROM $table WHERE device_id = ?").use { st -> st.setString(1, id); st.executeUpdate() }
            }
            val deleted = c.prepareStatement("DELETE FROM device WHERE id = ?").use { st -> st.setString(1, id); st.executeUpdate() > 0 }
            c.commit()
            deleted
        } catch (e: Exception) {
            c.rollback()
            throw e
        } finally {
            c.autoCommit = true
        }
    }

    override fun rename(id: String, name: String): Boolean = db { c ->
        c.prepareStatement("UPDATE device SET name = ? WHERE id = ?").use { st ->
            st.setString(1, name); st.setString(2, id)
            st.executeUpdate() > 0
        }
    }

    override fun insertSample(s: Sample) = db { c ->
        c.prepareStatement(
            """
            INSERT OR IGNORE INTO sample (device_id, ts, soc, battery_w, grid_w, backup_w, solar_w, mode, temperature_c,
                                          wifi_rssi, charged_total_wh, discharged_total_wh, activity)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use { st ->
            st.setString(1, s.deviceId); st.setLong(2, s.ts.toEpochMilli()); st.setInt(3, s.soc)
            st.setNullableInt(4, s.batteryW); st.setNullableInt(5, s.gridW); st.setNullableInt(6, s.backupW)
            st.setNullableInt(7, s.solarW); st.setString(8, s.mode); st.setNullableDouble(9, s.temperatureC)
            st.setNullableInt(10, s.wifiRssi); st.setNullableLong(11, s.chargedTotalWh); st.setNullableLong(12, s.dischargedTotalWh)
            st.setString(13, s.activity)
            st.executeUpdate()
        }
        c.prepareStatement("UPDATE device SET last_seen = max(COALESCE(last_seen, ?), ?) WHERE id = ?").use { st ->
            st.setLong(1, s.ts.toEpochMilli()); st.setLong(2, s.ts.toEpochMilli()); st.setString(3, s.deviceId)
            st.executeUpdate()
        }
        Unit
    }

    override fun devices(): List<DeviceRow> = db { c ->
        c.prepareStatement(
            """
            SELECT d.id, d.name, d.model, d.host, d.firmware, d.last_seen, s.*
            FROM device d
            LEFT JOIN sample s ON s.device_id = d.id AND s.ts = (SELECT max(ts) FROM sample WHERE device_id = d.id)
            ORDER BY d.name
            """.trimIndent(),
        ).use { st ->
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(
                        DeviceRow(
                            id = rs.getString(1), name = rs.getString(2), model = rs.getString(3), host = rs.getString(4),
                            firmware = rs.getNullableInt(5), lastSeen = rs.getNullableLong(6)?.let(Instant::ofEpochMilli),
                            latest = rs.getNullableLong("ts")?.let { sampleOf(rs) },
                        ),
                    )
                }
            }
        }
    }

    override fun samples(deviceId: String, from: Instant, to: Instant, maxPoints: Int): List<SamplePoint> = db { c ->
        val seconds = bucketSeconds(from, to, maxPoints)
        c.prepareStatement(
            """
            SELECT (ts / 1000 / ?) * ? AS bucket,
                   avg(soc), avg(battery_w), avg(grid_w), avg(backup_w), avg(wifi_rssi), avg(temperature_c)
            FROM sample WHERE device_id = ? AND ts >= ? AND ts < ?
            GROUP BY bucket ORDER BY bucket
            """.trimIndent(),
        ).use { st ->
            st.setLong(1, seconds); st.setLong(2, seconds); st.setString(3, deviceId)
            st.setLong(4, from.toEpochMilli()); st.setLong(5, to.toEpochMilli())
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(
                        SamplePoint(
                            Instant.ofEpochSecond(rs.getLong(1)), rs.getNullableDouble(2), rs.getNullableDouble(3),
                            rs.getNullableDouble(4), rs.getNullableDouble(5), rs.getNullableDouble(6), rs.getNullableDouble(7),
                        ),
                    )
                }
            }
        }
    }

    override fun insertBms(b: BmsSample) = db { c ->
        c.prepareStatement(
            """
            INSERT OR IGNORE INTO bms_sample (device_id, ts, voltage_v, current_a, soc, capacity_wh, charge_voltage_v, bms_temp_c,
                                              mosfet_temp_c, cell_temps_c, cells_mv, error_code, warning_code)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use { st ->
            st.setString(1, b.deviceId); st.setLong(2, b.ts.toEpochMilli())
            st.setNullableDouble(3, b.voltageV); st.setNullableDouble(4, b.currentA)
            st.setNullableInt(5, b.soc); st.setNullableInt(6, b.capacityWh); st.setNullableDouble(7, b.chargeVoltageV)
            st.setNullableDouble(8, b.bmsTempC); st.setNullableDouble(9, b.mosfetTempC)
            // Stored like PostgreSQL's real[]: single precision.
            st.setString(10, b.cellTempsC.joinToString(",") { it.toFloat().toString() })
            st.setString(11, b.cellsMv.joinToString(","))
            st.setNullableInt(12, b.errorCode); st.setNullableInt(13, b.warningCode)
            st.executeUpdate()
        }
        Unit
    }

    override fun latestBms(deviceId: String): BmsSample? = db { c ->
        c.prepareStatement("SELECT $BMS_COLUMNS FROM bms_sample WHERE device_id = ? ORDER BY ts DESC LIMIT 1").use { st ->
            st.setString(1, deviceId)
            st.executeQuery().use { rs -> if (rs.next()) bmsOf(deviceId, rs) else null }
        }
    }

    override fun bms(deviceId: String, from: Instant, to: Instant, maxPoints: Int): List<BmsSample> {
        val seconds = bucketSeconds(from, to, maxPoints)
        val rows = db { c ->
            c.prepareStatement("SELECT $BMS_COLUMNS FROM bms_sample WHERE device_id = ? AND ts >= ? AND ts < ? ORDER BY ts").use { st ->
                st.setString(1, deviceId); st.setLong(2, from.toEpochMilli()); st.setLong(3, to.toEpochMilli())
                st.executeQuery().use { rs -> buildList { while (rs.next()) add(bmsOf(deviceId, rs)) } }
            }
        }
        return rows.groupBy { it.ts.epochSecond / seconds * seconds }.map { (bucket, readings) ->
            BmsSample(
                deviceId = deviceId,
                ts = Instant.ofEpochSecond(bucket),
                voltageV = readings.mapNotNull { it.voltageV }.averageOrNull(),
                currentA = readings.mapNotNull { it.currentA }.averageOrNull(),
                soc = readings.mapNotNull { it.soc?.toDouble() }.averageOrNull()?.roundToInt(),
                capacityWh = readings.mapNotNull { it.capacityWh?.toDouble() }.averageOrNull()?.roundToInt(),
                chargeVoltageV = readings.mapNotNull { it.chargeVoltageV }.averageOrNull(),
                bmsTempC = readings.mapNotNull { it.bmsTempC }.averageOrNull(),
                mosfetTempC = readings.mapNotNull { it.mosfetTempC }.averageOrNull(),
                cellTempsC = perIndex(readings.map { it.cellTempsC }) { it.average().toFloat().toDouble() },
                cellsMv = perIndex(readings.map { r -> r.cellsMv.map(Int::toDouble) }) { it.average().roundToInt() },
                errorCode = readings.mapNotNull { it.errorCode }.maxOrNull(),
                warningCode = readings.mapNotNull { it.warningCode }.maxOrNull(),
            )
        }
    }

    override fun energy(
        deviceId: String, from: Instant, to: Instant, unit: EnergyUnit, zone: ZoneId, maxGap: Duration,
    ): List<EnergyBucket> {
        // Each reading's power counts until the next reading, at most maxGap; the last one has no successor.
        val sums = sortedMapOf<Instant, DoubleArray>()
        db { c ->
            c.prepareStatement("SELECT ts, grid_w, backup_w, activity FROM sample WHERE device_id = ? AND ts >= ? AND ts < ? ORDER BY ts").use { st ->
                st.setString(1, deviceId); st.setLong(2, from.toEpochMilli()); st.setLong(3, to.toEpochMilli())
                st.executeQuery().use { rs ->
                    var previous: Triple<Long, Int, Int>? = null
                    fun add(reading: Triple<Long, Int, Int>, nextTs: Long) {
                        val (ts, grid, backup) = reading
                        val dt = minOf((nextTs - ts) / 1000.0, maxGap.seconds.toDouble())
                        val sum = sums.getOrPut(bucketStart(Instant.ofEpochMilli(ts), unit, zone)) { DoubleArray(3) }
                        sum[0] += maxOf(-grid, 0) * dt
                        sum[1] += maxOf(grid, 0) * dt
                        sum[2] += maxOf(backup, 0) * dt
                    }
                    while (rs.next()) {
                        val activity = rs.getString(4)
                        val backup = if (activity == null || activity in HistoryRepository.DELIVERS_BACKUP) rs.getNullableInt(3) ?: 0 else 0
                        val reading = Triple(rs.getLong(1), rs.getNullableInt(2) ?: 0, backup)
                        previous?.let { add(it, reading.first) }
                        previous = reading
                    }
                }
            }
        }
        return sums.map { (start, s) -> EnergyBucket(start, s[0] / 3600.0, s[1] / 3600.0, s[2] / 3600.0) }
    }

    override fun activityChanges(deviceId: String, from: Instant, to: Instant, gap: Duration): List<ActivityRow> = db { c ->
        c.prepareStatement(
            """
            SELECT ts, activity, prev_ts FROM (
                SELECT ts, activity, lag(activity) OVER w AS prev_activity, lag(ts) OVER w AS prev_ts, lead(ts) OVER w AS next_ts
                FROM sample WHERE device_id = ? AND ts >= ? AND ts < ?
                WINDOW w AS (ORDER BY ts)
            )
            WHERE prev_ts IS NULL OR activity IS NOT prev_activity OR ts - prev_ts > ? OR next_ts IS NULL OR next_ts - ts > ?
            ORDER BY ts
            """.trimIndent(),
        ).use { st ->
            st.setString(1, deviceId); st.setLong(2, from.toEpochMilli()); st.setLong(3, to.toEpochMilli())
            st.setLong(4, gap.toMillis()); st.setLong(5, gap.toMillis())
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        val ts = rs.getLong(1)
                        val previous = rs.getNullableLong(3)
                        add(ActivityRow(Instant.ofEpochMilli(ts), rs.getString(2), previous != null && ts - previous > gap.toMillis()))
                    }
                }
            }
        }
    }

    override fun firstSample(deviceId: String): Instant? = db { c ->
        c.prepareStatement("SELECT min(ts) FROM sample WHERE device_id = ?").use { st ->
            st.setString(1, deviceId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getNullableLong(1)?.let(Instant::ofEpochMilli) else null }
        }
    }

    override fun insertEvent(deviceId: String?, ts: Instant, kind: String, severity: String, title: String, message: String, params: Map<String, String>) = db { c ->
        c.prepareStatement("INSERT INTO event (device_id, ts, kind, severity, title, message, params) VALUES (?, ?, ?, ?, ?, ?, ?)").use { st ->
            st.setString(1, deviceId); st.setLong(2, ts.toEpochMilli()); st.setString(3, kind)
            st.setString(4, severity); st.setString(5, title); st.setString(6, message); st.setString(7, EventParams.encode(params))
            st.executeUpdate()
        }
        Unit
    }

    override fun events(deviceId: String?, limit: Int, from: Instant?, kinds: Set<String>?): List<EventRow> = db { c ->
        val where = listOfNotNull(
            "device_id = ?".takeIf { deviceId != null },
            "ts >= ?".takeIf { from != null },
            kinds?.let { "kind IN (${it.joinToString { "?" }})" },
        ).takeIf { it.isNotEmpty() }?.joinToString(" AND ", prefix = "WHERE ") ?: ""
        c.prepareStatement("SELECT id, device_id, ts, kind, severity, title, message, params FROM event $where ORDER BY ts DESC LIMIT ?").use { st ->
            var i = 1
            if (deviceId != null) st.setString(i++, deviceId)
            if (from != null) st.setLong(i++, from.toEpochMilli())
            kinds?.forEach { st.setString(i++, it) }
            st.setInt(i, limit)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(
                        EventRow(
                            rs.getLong(1), rs.getString(2), Instant.ofEpochMilli(rs.getLong(3)), rs.getString(4), rs.getString(5), rs.getString(6),
                            rs.getString(7), EventParams.decode(rs.getString(8)),
                        ),
                    )
                }
            }
        }
    }

    private fun sampleOf(rs: ResultSet) = Sample(
        deviceId = rs.getString("device_id"),
        ts = Instant.ofEpochMilli(rs.getLong("ts")),
        soc = rs.getInt("soc"),
        batteryW = rs.getNullableInt("battery_w"),
        gridW = rs.getNullableInt("grid_w"),
        backupW = rs.getNullableInt("backup_w"),
        solarW = rs.getNullableInt("solar_w"),
        mode = rs.getString("mode"),
        temperatureC = rs.getNullableDouble("temperature_c"),
        wifiRssi = rs.getNullableInt("wifi_rssi"),
        chargedTotalWh = rs.getNullableLong("charged_total_wh"),
        dischargedTotalWh = rs.getNullableLong("discharged_total_wh"),
        activity = rs.getString("activity"),
    )

    /** Columns in the order of [BMS_COLUMNS]. */
    private fun bmsOf(deviceId: String, rs: ResultSet) = BmsSample(
        deviceId = deviceId,
        ts = Instant.ofEpochMilli(rs.getLong(1)),
        voltageV = rs.getNullableDouble(2),
        currentA = rs.getNullableDouble(3),
        soc = rs.getNullableInt(4),
        capacityWh = rs.getNullableInt(5),
        chargeVoltageV = rs.getNullableDouble(6),
        bmsTempC = rs.getNullableDouble(7),
        mosfetTempC = rs.getNullableDouble(8),
        cellTempsC = rs.getString(9).orEmpty().split(',').filter { it.isNotEmpty() }.map { it.toDouble() },
        cellsMv = rs.getString(10).orEmpty().split(',').filter { it.isNotEmpty() }.map { it.toInt() },
        errorCode = rs.getNullableInt(11),
        warningCode = rs.getNullableInt(12),
    )

    private companion object {
        const val BMS_COLUMNS = "ts, voltage_v, current_a, soc, capacity_wh, charge_voltage_v, bms_temp_c, mosfet_temp_c, " +
            "cell_temps_c, cells_mv, error_code, warning_code"

        /** Schema versions, applied in order and counted in `PRAGMA user_version`. */
        val MIGRATIONS = listOf(
            """
            CREATE TABLE device (
                id TEXT PRIMARY KEY, name TEXT NOT NULL, model TEXT NOT NULL, host TEXT, firmware INTEGER,
                first_seen INTEGER NOT NULL, last_seen INTEGER
            );
            CREATE TABLE sample (
                device_id TEXT NOT NULL REFERENCES device (id) ON DELETE CASCADE,
                ts INTEGER NOT NULL, soc INTEGER NOT NULL, battery_w INTEGER, grid_w INTEGER, backup_w INTEGER, solar_w INTEGER,
                mode TEXT, temperature_c REAL, wifi_rssi INTEGER, charged_total_wh INTEGER, discharged_total_wh INTEGER,
                PRIMARY KEY (device_id, ts)
            );
            CREATE TABLE event (
                id INTEGER PRIMARY KEY AUTOINCREMENT, device_id TEXT REFERENCES device (id) ON DELETE CASCADE,
                ts INTEGER NOT NULL, kind TEXT NOT NULL, severity TEXT NOT NULL, title TEXT NOT NULL, message TEXT NOT NULL
            );
            CREATE INDEX event_device_ts ON event (device_id, ts DESC);
            CREATE TABLE bms_sample (
                device_id TEXT NOT NULL REFERENCES device (id) ON DELETE CASCADE,
                ts INTEGER NOT NULL, voltage_v REAL, current_a REAL, soc INTEGER, capacity_wh INTEGER, charge_voltage_v REAL,
                bms_temp_c REAL, mosfet_temp_c REAL, cell_temps_c TEXT, cells_mv TEXT, error_code INTEGER, warning_code INTEGER,
                PRIMARY KEY (device_id, ts)
            );
            """,
            // What the battery was doing with each reading (grid outages, passthrough).
            "ALTER TABLE sample ADD COLUMN activity TEXT",
            // The values in each event's texts, so a page can write them in its own language.
            "ALTER TABLE event ADD COLUMN params TEXT",
            // Readings from before the activity was recorded get it from their power (as V6__infer_activity.sql).
            """
            UPDATE sample SET activity = CASE
                WHEN battery_w <= -50 AND grid_w > 0 THEN 'Discharging'
                WHEN battery_w <= -50 THEN 'Backup'
                WHEN battery_w >= 50 THEN 'Charging'
                WHEN backup_w > 0 THEN 'Bypass'
                ELSE 'Standby'
            END
            WHERE activity IS NULL AND battery_w IS NOT NULL
            """,
        )

        fun migrate(c: Connection) {
            val version = c.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { it.next(); it.getInt(1) } }
            MIGRATIONS.drop(version).forEachIndexed { i, script ->
                c.autoCommit = false
                try {
                    c.createStatement().use { st ->
                        script.split(';').map { it.trim() }.filter { it.isNotEmpty() }.forEach(st::execute)
                        st.execute("PRAGMA user_version = ${version + i + 1}")
                    }
                    c.commit()
                } catch (e: Exception) {
                    c.rollback()
                    throw e
                } finally {
                    c.autoCommit = true
                }
            }
        }

        fun bucketSeconds(from: Instant, to: Instant, maxPoints: Int) =
            (Duration.between(from, to).seconds / maxPoints.coerceAtLeast(1)).coerceAtLeast(1)

        /** Start of the calendar [unit] containing [at], in [zone]. */
        fun bucketStart(at: Instant, unit: EnergyUnit, zone: ZoneId): Instant {
            val local = at.atZone(zone)
            return when (unit) {
                EnergyUnit.Hour -> local.truncatedTo(ChronoUnit.HOURS)
                EnergyUnit.Day -> local.truncatedTo(ChronoUnit.DAYS)
                EnergyUnit.Month -> local.with(TemporalAdjusters.firstDayOfMonth()).truncatedTo(ChronoUnit.DAYS)
                EnergyUnit.Year -> local.with(TemporalAdjusters.firstDayOfYear()).truncatedTo(ChronoUnit.DAYS)
            }.toInstant()
        }

        fun List<Double>.averageOrNull() = if (isEmpty()) null else average()

        /** Averages position by position over lists that may differ in length; [finish] turns each average into a value. */
        fun <T> perIndex(lists: List<List<Double>>, finish: (List<Double>) -> T): List<T> =
            (0 until (lists.maxOfOrNull { it.size } ?: 0)).map { i -> finish(lists.mapNotNull { it.getOrNull(i) }) }
    }
}

private fun PreparedStatement.setNullableInt(index: Int, value: Int?) = if (value != null) setInt(index, value) else setNull(index, Types.INTEGER)
private fun PreparedStatement.setNullableLong(index: Int, value: Long?) = if (value != null) setLong(index, value) else setNull(index, Types.BIGINT)
private fun PreparedStatement.setNullableDouble(index: Int, value: Double?) = if (value != null) setDouble(index, value) else setNull(index, Types.REAL)
private fun ResultSet.getNullableInt(index: Int): Int? = getInt(index).takeUnless { wasNull() }
private fun ResultSet.getNullableInt(column: String): Int? = getInt(column).takeUnless { wasNull() }
private fun ResultSet.getNullableLong(index: Int): Long? = getLong(index).takeUnless { wasNull() }
private fun ResultSet.getNullableLong(column: String): Long? = getLong(column).takeUnless { wasNull() }
private fun ResultSet.getNullableDouble(index: Int): Double? = getDouble(index).takeUnless { wasNull() }
private fun ResultSet.getNullableDouble(column: String): Double? = getDouble(column).takeUnless { wasNull() }
