package dev.magnusv.venuslocal.server.hub.db

import dev.magnusv.venuslocal.server.hub.TestDatabase
import org.flywaydb.core.Flyway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Instant
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText

/** Two servers with different stores: PostgreSQL on one, SQLite on the other. */
class TwoStoresTest {
    private val id = "0a1b2c3de4f5"
    private fun sqlite() = SqliteHistoryRepository("jdbc:sqlite:${Files.createTempDirectory("history").resolve("history.db")}")

    private fun HistoryRepository.rows() = SyncRows(
        syncDevices(), removedDevices(), samplesFrom(id, Instant.EPOCH, 10_000), bmsFrom(id, Instant.EPOCH, 10_000), eventsFrom(Instant.EPOCH, 10_000),
    )

    @Test fun `history goes to the other store and back without a duplicate or a loss`() {
        val access = TestDatabase.emptyDatabase("round_trip")
        PostgresHistoryRepository(Database.connect(access.url, access.user, access.password)).use { main ->
            sqlite().use { spare ->
                val t0 = Instant.parse("2026-11-14T10:00:00Z")
                main.upsertDevice(id, "Garage", "Venus E 3.0", "192.168.0.101", 148)
                for (i in 0 until 500) main.insertSample(Sample(id, t0.plusSeconds(i * 15L).plusNanos(i * 1_001_001L), soc = i % 100, batteryW = i, temperatureC = 24.3, chargedTotalWh = 5_000_000_000))
                for (i in 0 until 20) main.insertBms(BmsSample(id, t0.plusSeconds(i * 300L).plusNanos(987_654_000), 53.1, cellTempsC = listOf(24.3, 23.5), cellsMv = listOf(3389, 3380)))
                main.insertEvent(id, t0, "LowBattery", "warning", "low", "20%", mapOf("soc" to "20"))
                main.insertEvent(null, t0, "battery-incident", "warning", "restart", "details")

                assertEquals(ImportCount(500, 20, 2), spare.importRows(main.rows()))
                assertEquals(ImportCount(0, 0, 0), main.importRows(spare.rows()))
                assertEquals(ImportCount(0, 0, 0), spare.importRows(main.rows()))
                fun HistoryRepository.toMillis() = samplesFrom(id, Instant.EPOCH, 10_000).map { it.copy(ts = Instant.ofEpochMilli(it.ts.toEpochMilli()), temperatureC = it.temperatureC?.toFloat()?.toDouble()) }
                assertEquals(main.toMillis(), spare.toMillis())
                assertEquals(main.latestBms(id)!!.cellsMv, spare.latestBms(id)!!.cellsMv)
            }
        }
    }

    @Test fun `readings can still arrive for a month that is already compressed`() {
        val access = TestDatabase.emptyDatabase("compressed")
        PostgresHistoryRepository(Database.connect(access.url, access.user, access.password)).use { main ->
            val t0 = Instant.parse("2026-01-05T10:00:00Z")
            main.upsertDevice(id, "Garage", "Venus E 3.0", null, 148)
            for (i in 0 until 100) main.insertSample(Sample(id, t0.plusSeconds(i * 30L), soc = 50))
            DriverManager.getConnection(access.url, access.user, access.password).use { c ->
                c.createStatement().use { st -> st.executeQuery("SELECT count(compress_chunk(ch)) FROM show_chunks('sample') ch").use { it.next(); assertTrue(it.getInt(1) > 0) } }
            }
            // Every 15 s: half of them are already there.
            val rows = SyncRows(samples = (0 until 200).map { Sample(id, t0.plusSeconds(it * 15L), soc = 50) })
            assertEquals(100, main.importRows(rows).samples)
            assertEquals(0, main.importRows(rows).samples)
            assertEquals(200, main.samplesFrom(id, t0, 1000).size)
            assertTrue(main.deleteDevice(id))
        }
    }

    @Test fun `the version before two servers still runs on this schema, and its events get their id later`() {
        val access = TestDatabase.emptyDatabase("way_back")
        PostgresHistoryRepository(Database.connect(access.url, access.user, access.password)).close()
        // Its migrations are the ones up to V6; it starts with the same Flyway settings.
        val older = Files.createTempDirectory("older").resolve("migration").createDirectory()
        for (name in listOf("V1__history", "V2__timescale", "V3__bms", "V4__activity", "V5__event_params", "V6__infer_activity")) {
            older.resolve("$name.sql").writeText(javaClass.getResource("/db/migration/$name.sql")!!.readText())
        }
        Flyway.configure().dataSource(access.url, access.user, access.password).locations("filesystem:$older").load().migrate()
        DriverManager.getConnection(access.url, access.user, access.password).use { c ->
            repeat(2) { c.createStatement().use { it.execute("INSERT INTO event (ts, kind, severity, title, message) VALUES (now(), 'GridLost', 'info', 'a', '')") } }
        }
        PostgresHistoryRepository(Database.connect(access.url, access.user, access.password)).use { repo ->
            assertEquals(2, repo.eventsFrom(Instant.EPOCH, 10).mapNotNull { it.uid }.distinct().size)
        }
    }
}
