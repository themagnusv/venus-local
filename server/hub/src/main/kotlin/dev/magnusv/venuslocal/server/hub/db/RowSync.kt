package dev.magnusv.venuslocal.server.hub.db

import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Instant

/** A battery as two servers exchange it. [nameAt] is when it was renamed; null while it has the name it was found with. */
data class SyncDevice(
    val id: String,
    val name: String,
    val nameAt: Instant?,
    val model: String,
    val host: String?,
    val firmware: Int?,
    val firstSeen: Instant,
    val lastSeen: Instant?,
)

/** Rows from the other server, for [HistoryRepository.importRows]. [removed] is when each battery was removed there. */
data class SyncRows(
    val devices: List<SyncDevice> = emptyList(),
    val removed: Map<String, Instant> = emptyMap(),
    val samples: List<Sample> = emptyList(),
    val bms: List<BmsSample> = emptyList(),
    val events: List<EventRow> = emptyList(),
)

/** Rows that were new here. */
data class ImportCount(val samples: Int, val bms: Int, val events: Int)

/**
 * Reading and merging rows between two servers. The same SQL runs on both stores; [Dialect] holds what
 * differs: how a time and a list are stored. The stores keep times to a different precision, so two
 * readings within the same millisecond are the same reading.
 */
class RowSync(private val dialect: Dialect) {
    interface Dialect {
        fun setTime(st: PreparedStatement, index: Int, value: Instant?)
        fun getTime(rs: ResultSet, index: Int): Instant?
        fun bindSample(st: PreparedStatement, s: Sample)
        fun sampleOf(rs: ResultSet): Sample
        fun bindBms(st: PreparedStatement, b: BmsSample)
        fun bmsOf(deviceId: String, rs: ResultSet): BmsSample
        fun eventOf(rs: ResultSet): EventRow
    }

    /** Gives events from before they had one an id; an earlier version run on this database leaves some too. */
    fun fillEventIds(c: Connection) {
        val missing = c.prepareStatement("SELECT $EVENT_COLUMNS FROM event WHERE uid IS NULL").use { st ->
            st.executeQuery().use { rs -> rs.rows { dialect.eventOf(rs) } }
        }
        if (missing.isEmpty()) return
        c.prepareStatement("UPDATE event SET uid = ? WHERE id = ?").use { st ->
            for (e in missing) {
                st.setString(1, "${e.ts.toEpochMilli()}-${e.kind}-${e.deviceId.orEmpty()}-${e.id}"); st.setLong(2, e.id)
                st.addBatch()
            }
            st.executeBatch()
        }
    }

    fun devices(c: Connection): List<SyncDevice> =
        c.prepareStatement("SELECT id, name, name_at, model, host, firmware, first_seen, last_seen FROM device ORDER BY id").use { st ->
            st.executeQuery().use { rs ->
                rs.rows {
                    SyncDevice(
                        id = rs.getString(1), name = rs.getString(2), nameAt = dialect.getTime(rs, 3), model = rs.getString(4),
                        host = rs.getString(5), firmware = rs.getInt(6).takeUnless { rs.wasNull() },
                        firstSeen = dialect.getTime(rs, 7)!!, lastSeen = dialect.getTime(rs, 8),
                    )
                }
            }
        }

    fun removed(c: Connection): Map<String, Instant> = c.prepareStatement("SELECT id, removed_at FROM removed_device").use { st ->
        st.executeQuery().use { rs -> rs.rows { rs.getString(1) to dialect.getTime(rs, 2)!! } }.toMap()
    }

    fun samplesFrom(c: Connection, deviceId: String, from: Instant, limit: Int): List<Sample> =
        c.prepareStatement("SELECT * FROM sample WHERE device_id = ? AND ts >= ? ORDER BY ts LIMIT ?").use { st ->
            st.setString(1, deviceId); dialect.setTime(st, 2, from); st.setInt(3, limit)
            st.executeQuery().use { rs -> rs.rows { dialect.sampleOf(rs) } }
        }

    fun bmsFrom(c: Connection, deviceId: String, from: Instant, limit: Int): List<BmsSample> =
        c.prepareStatement("SELECT $BMS_COLUMNS FROM bms_sample WHERE device_id = ? AND ts >= ? ORDER BY ts LIMIT ?").use { st ->
            st.setString(1, deviceId); dialect.setTime(st, 2, from); st.setInt(3, limit)
            st.executeQuery().use { rs -> rs.rows { dialect.bmsOf(deviceId, rs) } }
        }

    fun eventsFrom(c: Connection, from: Instant, limit: Int): List<EventRow> =
        c.prepareStatement("SELECT $EVENT_COLUMNS FROM event WHERE ts >= ? AND uid IS NOT NULL ORDER BY ts, id LIMIT ?").use { st ->
            dialect.setTime(st, 1, from); st.setInt(2, limit)
            st.executeQuery().use { rs -> rs.rows { dialect.eventOf(rs) } }
        }

    /** Removes a battery and what it recorded, and remembers when. False when there was none. */
    fun remove(c: Connection, id: String, at: Instant): Boolean = c.inTransaction {
        val deleted = delete(c, id)
        if (deleted) markRemoved(c, id, at)
        deleted
    }

    fun import(c: Connection, rows: SyncRows): ImportCount = c.inTransaction {
        val removed = removed(c).toMutableMap()
        val here = devices(c).associateBy { it.id }.toMutableMap()
        for ((id, at) in rows.removed) {
            if (removed[id]?.let { at <= it } == true) continue
            markRemoved(c, id, at)
            removed[id] = at
            // Found again after the removal: that one stays.
            if (here[id]?.let { it.firstSeen <= at } == true) { delete(c, id); here.remove(id) }
        }
        for (d in rows.devices) {
            if (removed[d.id]?.let { d.firstSeen <= it } == true) continue
            mergeDevice(c, here[d.id], d)
            here[d.id] = d
        }
        fun wanted(id: String, ts: Instant) = id in here && removed[id]?.let { ts <= it } != true

        val samples = rows.samples.filter { wanted(it.deviceId, it.ts) }.groupBy { it.deviceId }.values
            .flatMap { list -> list.newIn(c, "sample", list.first().deviceId) { it.ts } }
        c.insertAll(INSERT_SAMPLE, samples, dialect::bindSample)
        samples.groupBy { it.deviceId }.forEach { (id, list) -> seen(c, id, list.maxOf { it.ts }) }

        val bms = rows.bms.filter { wanted(it.deviceId, it.ts) }.groupBy { it.deviceId }.values
            .flatMap { list -> list.newIn(c, "bms_sample", list.first().deviceId) { it.ts } }
        c.insertAll(INSERT_BMS, bms, dialect::bindBms)

        val events = rows.events.filter { e -> e.uid != null && (e.deviceId == null || wanted(e.deviceId, e.ts)) }
            .distinctBy { it.uid }
            .filterNot { e -> c.prepareStatement("SELECT 1 FROM event WHERE uid = ?").use { st -> st.setString(1, e.uid); st.executeQuery().use { it.next() } } }
        c.insertAll(INSERT_EVENT, events, ::bindEvent)
        ImportCount(samples.size, bms.size, events.size)
    }

    fun bindEvent(st: PreparedStatement, e: EventRow) {
        st.setString(1, e.deviceId); dialect.setTime(st, 2, e.ts); st.setString(3, e.kind); st.setString(4, e.severity)
        st.setString(5, e.title); st.setString(6, e.message); st.setString(7, EventParams.encode(e.params)); st.setString(8, e.uid)
    }

    /** The newer name wins; address, model and firmware come from the server that heard the battery last. */
    private fun mergeDevice(c: Connection, mine: SyncDevice?, theirs: SyncDevice) {
        if (mine == null) {
            c.prepareStatement("INSERT INTO device (id, name, name_at, model, host, firmware, first_seen, last_seen) VALUES (?, ?, ?, ?, ?, ?, ?, ?)").use { st ->
                st.setString(1, theirs.id); st.setString(2, theirs.name); dialect.setTime(st, 3, theirs.nameAt); st.setString(4, theirs.model)
                st.setString(5, theirs.host); st.setObject(6, theirs.firmware, java.sql.Types.INTEGER)
                dialect.setTime(st, 7, theirs.firstSeen); dialect.setTime(st, 8, theirs.lastSeen)
                st.executeUpdate()
            }
            return
        }
        if (theirs.nameAt != null && (mine.nameAt == null || theirs.nameAt > mine.nameAt)) {
            c.prepareStatement("UPDATE device SET name = ?, name_at = ? WHERE id = ?").use { st ->
                st.setString(1, theirs.name); dialect.setTime(st, 2, theirs.nameAt); st.setString(3, theirs.id)
                st.executeUpdate()
            }
        }
        if (theirs.lastSeen != null && (mine.lastSeen == null || theirs.lastSeen > mine.lastSeen)) {
            c.prepareStatement("UPDATE device SET model = ?, host = COALESCE(?, host), firmware = COALESCE(?, firmware), last_seen = ? WHERE id = ?").use { st ->
                st.setString(1, theirs.model); st.setString(2, theirs.host); st.setObject(3, theirs.firmware, java.sql.Types.INTEGER)
                dialect.setTime(st, 4, theirs.lastSeen); st.setString(5, theirs.id)
                st.executeUpdate()
            }
        }
    }

    private fun seen(c: Connection, id: String, at: Instant) =
        c.prepareStatement("UPDATE device SET last_seen = ? WHERE id = ? AND (last_seen IS NULL OR last_seen < ?)").use { st ->
            dialect.setTime(st, 1, at); st.setString(2, id); dialect.setTime(st, 3, at)
            st.executeUpdate()
        }

    // Explicit deletes, so nothing depends on each store's foreign keys being on (they cascade, but an
    // SQLite file opened elsewhere may have them off).
    private fun delete(c: Connection, id: String): Boolean {
        for (table in listOf("sample", "bms_sample", "event")) {
            c.prepareStatement("DELETE FROM $table WHERE device_id = ?").use { st -> st.setString(1, id); st.executeUpdate() }
        }
        return c.prepareStatement("DELETE FROM device WHERE id = ?").use { st -> st.setString(1, id); st.executeUpdate() > 0 }
    }

    private fun markRemoved(c: Connection, id: String, at: Instant) =
        c.prepareStatement("INSERT INTO removed_device (id, removed_at) VALUES (?, ?) ON CONFLICT (id) DO UPDATE SET removed_at = excluded.removed_at").use { st ->
            st.setString(1, id); dialect.setTime(st, 2, at)
            st.executeUpdate()
        }

    /** The rows of one battery that [table] doesn't have yet, to the millisecond. */
    private fun <T> List<T>.newIn(c: Connection, table: String, deviceId: String, ts: (T) -> Instant): List<T> {
        val from = Instant.ofEpochMilli(minOf { ts(it).toEpochMilli() })
        val to = Instant.ofEpochMilli(maxOf { ts(it).toEpochMilli() } + 1)
        val known = c.prepareStatement("SELECT ts FROM $table WHERE device_id = ? AND ts >= ? AND ts < ?").use { st ->
            st.setString(1, deviceId); dialect.setTime(st, 2, from); dialect.setTime(st, 3, to)
            st.executeQuery().use { rs -> rs.rows { dialect.getTime(rs, 1)!!.toEpochMilli() } }
        }.toHashSet()
        return filter { known.add(ts(it).toEpochMilli()) }
    }

    private fun <T> Connection.insertAll(sql: String, rows: List<T>, bind: (PreparedStatement, T) -> Unit) {
        if (rows.isEmpty()) return
        prepareStatement(sql).use { st ->
            for (row in rows) { bind(st, row); st.addBatch() }
            st.executeBatch()
        }
    }

    companion object {
        const val INSERT_SAMPLE =
            "INSERT INTO sample (device_id, ts, soc, battery_w, grid_w, backup_w, solar_w, mode, temperature_c, " +
                "wifi_rssi, charged_total_wh, discharged_total_wh, activity) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING"
        const val INSERT_BMS =
            "INSERT INTO bms_sample (device_id, ts, voltage_v, current_a, soc, capacity_wh, charge_voltage_v, bms_temp_c, " +
                "mosfet_temp_c, cell_temps_c, cells_mv, error_code, warning_code) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT DO NOTHING"
        const val INSERT_EVENT =
            "INSERT INTO event (device_id, ts, kind, severity, title, message, params, uid) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
        const val BMS_COLUMNS = "ts, voltage_v, current_a, soc, capacity_wh, charge_voltage_v, bms_temp_c, mosfet_temp_c, " +
            "cell_temps_c, cells_mv, error_code, warning_code"
        const val EVENT_COLUMNS = "id, device_id, ts, kind, severity, title, message, params, uid"
    }
}

private fun <T> ResultSet.rows(read: () -> T): List<T> = buildList { while (next()) add(read()) }

internal fun <T> Connection.inTransaction(block: () -> T): T {
    autoCommit = false
    try {
        return block().also { commit() }
    } catch (e: Exception) {
        rollback()
        throw e
    } finally {
        autoCommit = true
    }
}
