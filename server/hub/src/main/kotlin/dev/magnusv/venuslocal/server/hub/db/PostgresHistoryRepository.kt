package dev.magnusv.venuslocal.server.hub.db

import java.sql.ResultSet
import java.sql.Timestamp
import java.sql.Types
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** History in PostgreSQL (TimescaleDB when available); aggregation runs in the database. */
class PostgresHistoryRepository(private val db: Database) : HistoryRepository {
    override fun close() = db.close()

    override val kind = "PostgreSQL"

    override fun sizeBytes(): Long? = db.connection { c ->
        c.prepareStatement("SELECT pg_database_size(current_database())").use { st ->
            st.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
        }
    }

    override fun upsertDevice(id: String, name: String, model: String, host: String?, firmware: Int?): Unit = db.connection { c ->
        c.prepareStatement(
            """
            INSERT INTO device (id, name, model, host, firmware) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (id) DO UPDATE SET model = EXCLUDED.model,
                host = COALESCE(EXCLUDED.host, device.host), firmware = COALESCE(EXCLUDED.firmware, device.firmware)
            """.trimIndent(),
        ).use { st ->
            st.setString(1, id); st.setString(2, name); st.setString(3, model)
            st.setString(4, host); st.setNullableInt(5, firmware)
            st.executeUpdate()
        }
    }

    // Explicit deletes in one transaction, so nothing depends on each store's foreign keys being on
    // (they cascade, but an SQLite file opened elsewhere may have them off).
    override fun deleteDevice(id: String): Boolean = db.connection { c ->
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

    override fun rename(id: String, name: String): Boolean = db.connection { c ->
        c.prepareStatement("UPDATE device SET name = ? WHERE id = ?").use { st ->
            st.setString(1, name); st.setString(2, id)
            st.executeUpdate() > 0
        }
    }

    override fun insertSample(s: Sample): Unit = db.connection { c ->
        c.prepareStatement(
            """
            INSERT INTO sample (device_id, ts, soc, battery_w, grid_w, backup_w, solar_w, mode, temperature_c,
                                wifi_rssi, charged_total_wh, discharged_total_wh, activity)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
            """.trimIndent(),
        ).use { st ->
            st.setString(1, s.deviceId); st.setTimestamp(2, Timestamp.from(s.ts)); st.setInt(3, s.soc)
            st.setNullableInt(4, s.batteryW); st.setNullableInt(5, s.gridW); st.setNullableInt(6, s.backupW)
            st.setNullableInt(7, s.solarW); st.setString(8, s.mode)
            if (s.temperatureC != null) st.setDouble(9, s.temperatureC) else st.setNull(9, Types.REAL)
            st.setNullableInt(10, s.wifiRssi)
            if (s.chargedTotalWh != null) st.setLong(11, s.chargedTotalWh) else st.setNull(11, Types.BIGINT)
            if (s.dischargedTotalWh != null) st.setLong(12, s.dischargedTotalWh) else st.setNull(12, Types.BIGINT)
            st.setString(13, s.activity)
            st.executeUpdate()
        }
        c.prepareStatement("UPDATE device SET last_seen = GREATEST(COALESCE(last_seen, ?), ?) WHERE id = ?").use { st ->
            st.setTimestamp(1, Timestamp.from(s.ts)); st.setTimestamp(2, Timestamp.from(s.ts)); st.setString(3, s.deviceId)
            st.executeUpdate()
        }
    }

    override fun devices(): List<DeviceRow> = db.connection { c ->
        c.prepareStatement(
            """
            SELECT d.id, d.name, d.model, d.host, d.firmware, d.last_seen, s.*
            FROM device d
            LEFT JOIN LATERAL (SELECT * FROM sample WHERE device_id = d.id ORDER BY ts DESC LIMIT 1) s ON true
            ORDER BY d.name
            """.trimIndent(),
        ).use { st ->
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(
                        DeviceRow(
                            id = rs.getString(1), name = rs.getString(2), model = rs.getString(3), host = rs.getString(4),
                            firmware = rs.getNullableInt(5), lastSeen = rs.getTimestamp(6)?.toInstant(),
                            latest = rs.getTimestamp("ts")?.let { sampleOf(rs) },
                        ),
                    )
                }
            }
        }
    }

    override fun samples(deviceId: String, from: Instant, to: Instant, maxPoints: Int): List<SamplePoint> = db.connection { c ->
        val seconds = (Duration.between(from, to).seconds / maxPoints.coerceAtLeast(1)).coerceAtLeast(1)
        c.prepareStatement(
            """
            SELECT to_timestamp(floor(extract(epoch FROM ts) / ?) * ?) AS bucket,
                   avg(soc), avg(battery_w), avg(grid_w), avg(backup_w), avg(wifi_rssi), avg(temperature_c)
            FROM sample WHERE device_id = ? AND ts >= ? AND ts < ?
            GROUP BY bucket ORDER BY bucket
            """.trimIndent(),
        ).use { st ->
            st.setLong(1, seconds); st.setLong(2, seconds); st.setString(3, deviceId)
            st.setTimestamp(4, Timestamp.from(from)); st.setTimestamp(5, Timestamp.from(to))
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(
                        SamplePoint(
                            rs.getTimestamp(1).toInstant(), rs.getNullableDouble(2), rs.getNullableDouble(3),
                            rs.getNullableDouble(4), rs.getNullableDouble(5), rs.getNullableDouble(6), rs.getNullableDouble(7),
                        ),
                    )
                }
            }
        }
    }

    override fun insertBms(b: BmsSample): Unit = db.connection { c ->
        c.prepareStatement(
            """
            INSERT INTO bms_sample (device_id, ts, voltage_v, current_a, soc, capacity_wh, charge_voltage_v, bms_temp_c,
                                    mosfet_temp_c, cell_temps_c, cells_mv, error_code, warning_code)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
            """.trimIndent(),
        ).use { st ->
            st.setString(1, b.deviceId); st.setTimestamp(2, Timestamp.from(b.ts))
            st.setNullableDouble(3, b.voltageV); st.setNullableDouble(4, b.currentA)
            st.setNullableInt(5, b.soc); st.setNullableInt(6, b.capacityWh); st.setNullableDouble(7, b.chargeVoltageV)
            st.setNullableDouble(8, b.bmsTempC); st.setNullableDouble(9, b.mosfetTempC)
            st.setArray(10, c.createArrayOf("real", b.cellTempsC.map { it.toFloat() }.toTypedArray()))
            st.setArray(11, c.createArrayOf("integer", b.cellsMv.toTypedArray()))
            st.setNullableInt(12, b.errorCode); st.setNullableInt(13, b.warningCode)
            st.executeUpdate()
        }
    }

    override fun latestBms(deviceId: String): BmsSample? = db.connection { c ->
        c.prepareStatement(
            """
            SELECT ts, voltage_v, current_a, soc, capacity_wh, charge_voltage_v, bms_temp_c, mosfet_temp_c,
                   cell_temps_c, cells_mv, error_code, warning_code
            FROM bms_sample WHERE device_id = ? ORDER BY ts DESC LIMIT 1
            """.trimIndent(),
        ).use { st ->
            st.setString(1, deviceId)
            st.executeQuery().use { rs -> if (rs.next()) bmsOf(deviceId, rs) else null }
        }
    }

    override fun bms(deviceId: String, from: Instant, to: Instant, maxPoints: Int): List<BmsSample> = db.connection { c ->
        val seconds = (Duration.between(from, to).seconds / maxPoints.coerceAtLeast(1)).coerceAtLeast(1)
        // The lists are averaged per position: unnest with the index, average, put back in order.
        c.prepareStatement(
            """
            WITH b AS (
                SELECT to_timestamp(floor(extract(epoch FROM ts) / ?) * ?) AS bucket, *
                FROM bms_sample WHERE device_id = ? AND ts >= ? AND ts < ?
            )
            SELECT bucket, avg(voltage_v), avg(current_a), round(avg(soc)), round(avg(capacity_wh)), avg(charge_voltage_v),
                   avg(bms_temp_c), avg(mosfet_temp_c),
                   (SELECT array_agg(v ORDER BY i) FROM (
                       SELECT u.i, avg(u.t)::real AS v FROM b x, unnest(x.cell_temps_c) WITH ORDINALITY u(t, i)
                       WHERE x.bucket = b.bucket GROUP BY u.i) t),
                   (SELECT array_agg(v ORDER BY i) FROM (
                       SELECT u.i, round(avg(u.mv))::integer AS v FROM b x, unnest(x.cells_mv) WITH ORDINALITY u(mv, i)
                       WHERE x.bucket = b.bucket GROUP BY u.i) m),
                   max(error_code), max(warning_code)
            FROM b GROUP BY bucket ORDER BY bucket
            """.trimIndent(),
        ).use { st ->
            st.setLong(1, seconds); st.setLong(2, seconds); st.setString(3, deviceId)
            st.setTimestamp(4, Timestamp.from(from)); st.setTimestamp(5, Timestamp.from(to))
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(bmsOf(deviceId, rs)) } }
        }
    }

    /** Columns in the order of [latestBms]; [bms] returns the same shape. */
    private fun bmsOf(deviceId: String, rs: ResultSet) = BmsSample(
        deviceId = deviceId,
        ts = rs.getTimestamp(1).toInstant(),
        voltageV = rs.getNullableDouble(2),
        currentA = rs.getNullableDouble(3),
        soc = rs.getNullableInt(4),
        capacityWh = rs.getNullableInt(5),
        chargeVoltageV = rs.getNullableDouble(6),
        bmsTempC = rs.getNullableDouble(7),
        mosfetTempC = rs.getNullableDouble(8),
        cellTempsC = rs.getNumbers(9).map { it.toDouble() },
        cellsMv = rs.getNumbers(10).map { it.toInt() },
        errorCode = rs.getNullableInt(11),
        warningCode = rs.getNullableInt(12),
    )

    override fun energy(
        deviceId: String, from: Instant, to: Instant, unit: EnergyUnit, zone: ZoneId,
        maxGap: Duration,
    ): List<EnergyBucket> = db.connection { c ->
        c.prepareStatement(
            """
            WITH s AS (
                -- LEAST() skips NULLs, so the last reading (no successor) must stay NULL explicitly.
                SELECT ts, grid_w,
                       CASE WHEN activity IS NULL OR activity IN ($DELIVERS_BACKUP_SQL) THEN backup_w ELSE 0 END AS backup_w,
                       CASE WHEN lead(ts) OVER (ORDER BY ts) IS NULL THEN NULL
                            ELSE LEAST(extract(epoch FROM lead(ts) OVER (ORDER BY ts) - ts), ?) END AS dt
                FROM sample WHERE device_id = ? AND ts >= ? AND ts < ?
            )
            SELECT date_trunc('${unit.name.lowercase()}', ts AT TIME ZONE ?) AT TIME ZONE ? AS bucket,
                   sum(GREATEST(-COALESCE(grid_w, 0), 0) * dt) / 3600.0,
                   sum(GREATEST(COALESCE(grid_w, 0), 0) * dt) / 3600.0,
                   sum(GREATEST(COALESCE(backup_w, 0), 0) * dt) / 3600.0
            FROM s WHERE dt IS NOT NULL
            GROUP BY bucket ORDER BY bucket
            """.trimIndent(),
        ).use { st ->
            st.setLong(1, maxGap.seconds); st.setString(2, deviceId)
            st.setTimestamp(3, Timestamp.from(from)); st.setTimestamp(4, Timestamp.from(to))
            st.setString(5, zone.id); st.setString(6, zone.id)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(EnergyBucket(rs.getTimestamp(1).toInstant(), rs.getDouble(2), rs.getDouble(3), rs.getDouble(4)))
                }
            }
        }
    }

    override fun activityChanges(deviceId: String, from: Instant, to: Instant, gap: Duration): List<ActivityRow> = db.connection { c ->
        c.prepareStatement(
            """
            SELECT ts, activity, prev_ts FROM (
                SELECT ts, activity, lag(activity) OVER w AS prev_activity, lag(ts) OVER w AS prev_ts, lead(ts) OVER w AS next_ts
                FROM sample WHERE device_id = ? AND ts >= ? AND ts < ?
                WINDOW w AS (ORDER BY ts)
            ) s
            WHERE prev_ts IS NULL OR activity IS DISTINCT FROM prev_activity
               OR extract(epoch FROM ts - prev_ts) * 1000 > ? OR next_ts IS NULL OR extract(epoch FROM next_ts - ts) * 1000 > ?
            ORDER BY ts
            """.trimIndent(),
        ).use { st ->
            st.setString(1, deviceId); st.setTimestamp(2, Timestamp.from(from)); st.setTimestamp(3, Timestamp.from(to))
            st.setLong(4, gap.toMillis()); st.setLong(5, gap.toMillis())
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        val ts = rs.getTimestamp(1).toInstant()
                        val previous = rs.getTimestamp(3)?.toInstant()
                        add(ActivityRow(ts, rs.getString(2), previous != null && Duration.between(previous, ts) > gap))
                    }
                }
            }
        }
    }

    override fun firstSample(deviceId: String): Instant? = db.connection { c ->
        c.prepareStatement("SELECT min(ts) FROM sample WHERE device_id = ?").use { st ->
            st.setString(1, deviceId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getTimestamp(1)?.toInstant() else null }
        }
    }

    override fun insertEvent(deviceId: String?, ts: Instant, kind: String, severity: String, title: String, message: String, params: Map<String, String>): Unit = db.connection { c ->
        c.prepareStatement("INSERT INTO event (device_id, ts, kind, severity, title, message, params) VALUES (?, ?, ?, ?, ?, ?, ?)").use { st ->
            st.setString(1, deviceId); st.setTimestamp(2, Timestamp.from(ts)); st.setString(3, kind)
            st.setString(4, severity); st.setString(5, title); st.setString(6, message); st.setString(7, EventParams.encode(params))
            st.executeUpdate()
        }
    }

    override fun events(deviceId: String?, limit: Int, from: Instant?, kinds: Set<String>?): List<EventRow> = db.connection { c ->
        val where = listOfNotNull(
            "device_id = ?".takeIf { deviceId != null },
            "ts >= ?".takeIf { from != null },
            kinds?.let { "kind IN (${it.joinToString { "?" }})" },
        ).takeIf { it.isNotEmpty() }?.joinToString(" AND ", prefix = "WHERE ") ?: ""
        c.prepareStatement("SELECT id, device_id, ts, kind, severity, title, message, params FROM event $where ORDER BY ts DESC LIMIT ?").use { st ->
            var i = 1
            if (deviceId != null) st.setString(i++, deviceId)
            if (from != null) st.setTimestamp(i++, Timestamp.from(from))
            kinds?.forEach { st.setString(i++, it) }
            st.setInt(i, limit)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(
                        EventRow(
                            rs.getLong(1), rs.getString(2), rs.getTimestamp(3).toInstant(), rs.getString(4), rs.getString(5), rs.getString(6),
                            rs.getString(7), EventParams.decode(rs.getString(8)),
                        ),
                    )
                }
            }
        }
    }

    private fun sampleOf(rs: ResultSet) = Sample(
        deviceId = rs.getString("device_id"),
        ts = rs.getTimestamp("ts").toInstant(),
        soc = rs.getInt("soc"),
        batteryW = rs.getNullableInt("battery_w"),
        gridW = rs.getNullableInt("grid_w"),
        backupW = rs.getNullableInt("backup_w"),
        solarW = rs.getNullableInt("solar_w"),
        mode = rs.getString("mode"),
        temperatureC = rs.getNullableDouble("temperature_c"),
        wifiRssi = rs.getNullableInt("wifi_rssi"),
        chargedTotalWh = rs.getLong("charged_total_wh").takeUnless { rs.wasNull() },
        dischargedTotalWh = rs.getLong("discharged_total_wh").takeUnless { rs.wasNull() },
        activity = rs.getString("activity"),
    )
}

private fun java.sql.PreparedStatement.setNullableInt(index: Int, value: Int?) =
    if (value != null) setInt(index, value) else setNull(index, Types.INTEGER)

private fun java.sql.PreparedStatement.setNullableDouble(index: Int, value: Double?) =
    if (value != null) setDouble(index, value) else setNull(index, Types.REAL)

private fun ResultSet.getNumbers(index: Int): List<Number> =
    (getArray(index)?.array as? Array<*>)?.map { it as Number } ?: emptyList()

private fun ResultSet.getNullableInt(index: Int): Int? = getInt(index).takeUnless { wasNull() }
private fun ResultSet.getNullableInt(column: String): Int? = getInt(column).takeUnless { wasNull() }
private fun ResultSet.getNullableDouble(index: Int): Double? = getDouble(index).takeUnless { wasNull() }
private fun ResultSet.getNullableDouble(column: String): Double? = getDouble(column).takeUnless { wasNull() }

/** HistoryRepository.DELIVERS_BACKUP as an SQL list; fixed names, never user input. */
private val DELIVERS_BACKUP_SQL = HistoryRepository.DELIVERS_BACKUP.joinToString { "'$it'" }
