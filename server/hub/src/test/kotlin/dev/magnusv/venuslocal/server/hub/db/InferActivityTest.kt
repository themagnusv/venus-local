package dev.magnusv.venuslocal.server.hub.db

import dev.magnusv.venuslocal.server.hub.history.Outages
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Instant

/** Readings stored before the activity was recorded get it from their power, so past outages show. */
class InferActivityTest {
    @Test fun `old readings without an activity get it from their power, and their outage shows`() {
        val url = "jdbc:sqlite:${Files.createTempDirectory("history").resolve("history.db")}"
        val id = "0a1b2c3de4f5"
        val start = Instant.parse("2026-12-08T14:00:00Z")
        SqliteHistoryRepository(url).apply {
            upsertDevice(id, "Garage", "Venus E 3.0", "192.168.0.101", 148)
            // Bypass, then the grid goes for an hour (the battery runs the socket), then it charges again.
            for (i in 0 until 20) insertSample(Sample(id, start.plusSeconds(i * 60L), soc = 100, batteryW = -20, gridW = 0, backupW = 400))
            for (i in 20 until 80) insertSample(Sample(id, start.plusSeconds(i * 60L), soc = 95, batteryW = -420, gridW = 0, backupW = 400))
            for (i in 80 until 100) insertSample(Sample(id, start.plusSeconds(i * 60L), soc = 90, batteryW = 1500, gridW = 0, backupW = 400))
        }
        // As a database from before the activity was recorded: no activity, and the migrations since not yet run.
        DriverManager.getConnection(url).use { c ->
            c.createStatement().use { it.executeUpdate("UPDATE sample SET activity = NULL") }
            for (sql in listOf(
                "DROP INDEX event_uid", "ALTER TABLE event DROP COLUMN uid", "ALTER TABLE device DROP COLUMN name_at",
                "DROP TABLE removed_device", "PRAGMA user_version = 3",
            )) c.createStatement().use { it.executeUpdate(sql) }
        }
        val repo = SqliteHistoryRepository(url)
        val rows = repo.activityChanges(id, start.minusSeconds(60), start.plusSeconds(100 * 60L))
        assertEquals(listOf("Bypass", "Backup", "Charging"), rows.map { it.activity }.distinct())
        val outages = Outages.from(rows, start.plusSeconds(200 * 60L))
        assertEquals(1, outages.size)
        assertEquals(start.plusSeconds(20 * 60L), outages.single().from)
        assertEquals(start.plusSeconds(80 * 60L), outages.single().to)
    }
}
