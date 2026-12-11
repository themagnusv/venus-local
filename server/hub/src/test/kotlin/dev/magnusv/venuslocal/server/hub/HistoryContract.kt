package dev.magnusv.venuslocal.server.hub

import dev.magnusv.venuslocal.server.hub.db.BmsSample
import dev.magnusv.venuslocal.server.hub.db.EnergyUnit
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.db.Sample
import dev.magnusv.venuslocal.server.hub.db.SqliteHistoryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

/** What every history store must do; each store runs the same tests below. */
abstract class HistoryContract {
    protected abstract val repo: HistoryRepository
    private val zone = ZoneId.of("Europe/Kyiv")

    @Test
    fun energyIntegratesPowerAndSkipsGaps() {
        val id = "energy-test"
        repo.upsertDevice(id, "Battery", "Venus E 3.0", "192.168.0.111", 148)
        val start = Instant.parse("2026-11-14T10:00:00Z") // 12:00 in Kyiv
        // One hour charging at 1000 W (grid_w = -1000), sampled every 30 s.
        for (i in 0..120) repo.insertSample(Sample(id, start.plusSeconds(i * 30L), soc = 50, gridW = -1000, backupW = 40))
        // A two-hour gap, then 30 minutes delivering 800 W.
        val later = start.plusSeconds(3 * 3600L)
        for (i in 0..60) repo.insertSample(Sample(id, later.plusSeconds(i * 30L), soc = 60, gridW = 800, backupW = 0))

        val buckets = repo.energy(id, start.minusSeconds(3600), later.plusSeconds(7200), EnergyUnit.Day, zone)
        assertEquals(1, buckets.size)
        val day = buckets.single()
        assertEquals(Instant.parse("2026-11-13T22:00:00Z"), day.start) // midnight in Kyiv
        // The gap counts as 5 minutes (the max gap) at the last charging reading.
        assertEquals(1000.0 + 1000.0 * 5 / 60, day.gridInWh, 1.0)
        assertEquals(400.0, day.gridOutWh, 1.0)
        assertEquals(40.0 + 40.0 * 5 / 60, day.backupWh, 1.0)

        val hours = repo.energy(id, start, later.plusSeconds(7200), EnergyUnit.Hour, zone)
        assertEquals(listOf("2026-11-14T10:00:00Z", "2026-11-14T11:00:00Z", "2026-11-14T13:00:00Z"), hours.map { it.start.toString() })
        val months = repo.energy(id, start, later.plusSeconds(7200), EnergyUnit.Month, zone)
        assertEquals(Instant.parse("2026-10-31T22:00:00Z"), months.single().start)
        assertEquals(start, repo.firstSample(id))
    }

    @Test
    fun removingABatteryForgetsItsHistoryAndNothingElse() {
        val gone = "removed-test"
        val kept = "kept-test"
        val at = Instant.parse("2026-11-14T10:00:00Z")
        for (id in listOf(gone, kept)) {
            repo.upsertDevice(id, id, "Venus E 3.0", null, 148)
            repo.insertSample(Sample(id, at, soc = 50))
            repo.insertEvent(id, at, "LowBattery", "warning", "low", "20%")
        }
        assertTrue(repo.deleteDevice(gone))
        assertTrue(!repo.deleteDevice(gone))
        assertTrue(repo.devices().none { it.id == gone } && repo.devices().any { it.id == kept })
        assertEquals(null, repo.firstSample(gone))
        assertTrue(repo.events(gone, 10).isEmpty())
        assertEquals(at, repo.firstSample(kept))
        assertEquals(1, repo.events(kept, 10).size)
    }

    @Test
    fun backupPowerCountsAsDeliveredOnlyWhileTheBatterySupplies() {
        val id = "passthrough-test"
        repo.upsertDevice(id, "Battery", "Venus E 3.0", null, 148)
        val start = Instant.parse("2026-11-14T10:00:00Z")
        // An hour full on the grid: the socket's 160 W pass through (bypass), then an hour off-grid at 1,000 W.
        for (i in 0..120) repo.insertSample(Sample(id, start.plusSeconds(i * 30L), soc = 100, gridW = 0, backupW = 160, activity = "Bypass"))
        val outage = start.plusSeconds(3600 + 30)
        for (i in 0..120) repo.insertSample(Sample(id, outage.plusSeconds(i * 30L), soc = 90, gridW = 0, backupW = 1000, activity = "Backup"))
        val day = repo.energy(id, start, outage.plusSeconds(7200), EnergyUnit.Day, zone).single()
        assertEquals(1000.0, day.backupWh, 2.0)
    }

    @Test
    fun eventsKeepTheirValuesAndCanBeAskedForFromATime() {
        val id = "events-from-test"
        repo.upsertDevice(id, "Garage", "Venus E 3.0", null, null)
        val t0 = Instant.parse("2026-11-14T10:00:00Z")
        repo.insertEvent(id, t0, "GridLost", "info", "Garage: grid power lost", "", mapOf("name" to "Garage"))
        repo.insertEvent(id, t0.plusSeconds(3600), "LowBattery", "warning", "Garage is low", "Charge is at 20%.", mapOf("name" to "Garage", "soc" to "20"))
        val recent = repo.events(id, 10, from = t0.plusSeconds(60))
        assertEquals(listOf("LowBattery"), recent.map { it.kind })
        assertEquals(mapOf("name" to "Garage", "soc" to "20"), recent.single().params)
        assertEquals(2, repo.events(id, 10).size)
    }

    @Test
    fun activityChangesAreTheTurnsAndTheGapsNotEveryReading() {
        val id = "activity-test"
        repo.upsertDevice(id, "Battery", "Venus E 3.0", null, null)
        val t0 = Instant.parse("2026-11-14T10:00:00Z")
        val at = { s: Long -> t0.plusSeconds(s) }
        listOf(0L to "Bypass", 15L to "Bypass", 30L to "Backup", 45L to "Backup", 60L to "Backup", 1000L to "Backup", 1015L to "Charging", 1030L to "Charging")
            .forEach { (s, a) -> repo.insertSample(Sample(id, at(s), soc = 50, activity = a)) }
        val rows = repo.activityChanges(id, t0, at(2000))
        assertEquals(listOf(0L, 30L, 60L, 1000L, 1015L, 1030L), rows.map { it.ts.epochSecond - t0.epochSecond })
        assertEquals(listOf(false, false, false, true, false, false), rows.map { it.gapBefore })
    }

    @Test
    fun devicesShowTheLatestReading() {
        val id = "latest-test"
        repo.upsertDevice(id, "Second", "Venus E 3.0", null, null)
        repo.insertSample(Sample(id, Instant.parse("2026-11-14T10:00:00Z"), soc = 10))
        repo.insertSample(Sample(id, Instant.parse("2026-11-14T10:00:30Z"), soc = 11, wifiRssi = -60, activity = "Backup"))
        // The same moment again is ignored.
        repo.insertSample(Sample(id, Instant.parse("2026-11-14T10:00:30Z"), soc = 99))
        repo.upsertDevice(id, "Second", "Venus E 3.0", "192.168.0.5", 151)
        // A rename sticks; recording the battery again doesn't undo it.
        assertTrue(repo.rename(id, "Garage"))
        repo.upsertDevice(id, "Venus E 3.0 e4f5", "Venus E 3.0", null, null)
        assertEquals(false, repo.rename("nothing", "x"))
        val device = repo.devices().single { it.id == id }
        assertEquals("Garage", device.name)
        assertTrue((repo.sizeBytes() ?: 0) > 0)
        assertEquals(11, device.latest?.soc)
        assertEquals(-60, device.latest?.wifiRssi)
        assertEquals("Backup", device.latest?.activity)
        assertEquals("192.168.0.5", device.host)
        assertEquals(151, device.firmware)
        assertEquals(Instant.parse("2026-11-14T10:00:30Z"), device.lastSeen)
    }

    @Test
    fun samplesAreAveragedPerBucket() {
        val id = "chart-test"
        repo.upsertDevice(id, "Chart", "Venus E 3.0", null, null)
        val start = Instant.parse("2026-11-20T00:00:00Z")
        repo.insertSample(Sample(id, start, soc = 40, gridW = -100))
        repo.insertSample(Sample(id, start.plusSeconds(60), soc = 50, gridW = -300))
        repo.insertSample(Sample(id, start.plusSeconds(3700), soc = 90))
        val points = repo.samples(id, start, start.plusSeconds(7200), maxPoints = 2)
        assertEquals(listOf(start, start.plusSeconds(3600)), points.map { it.ts })
        assertEquals(45.0, points[0].soc!!, 1e-6)
        assertEquals(-200.0, points[0].gridW!!, 1e-6)
        assertEquals(null, points[1].gridW)
    }

    @Test
    fun bmsReadingsAreAveragedPerBucketAndIndex() {
        val id = "bms-test"
        repo.upsertDevice(id, "Bms", "Venus E 3.0", null, null)
        val start = Instant.parse("2026-11-22T10:00:00Z")
        repo.insertBms(BmsSample(id, start, 54.0, -0.4, 100, 5120, 57.6, 24.0, 27.1, listOf(24.3, 23.5), listOf(3389, 3380), 0, 0))
        repo.insertBms(BmsSample(id, start.plusSeconds(300), 53.0, -1.0, 98, 5120, 57.6, 26.0, 28.1, listOf(25.3, 24.5), listOf(3371, 3360), 0, 3))
        repo.insertBms(BmsSample(id, start.plusSeconds(7200), 52.0, cellTempsC = emptyList(), cellsMv = emptyList()))
        repo.insertSample(Sample(id, start, soc = 100, temperatureC = 24.0))
        repo.insertSample(Sample(id, start.plusSeconds(60), soc = 100, temperatureC = 25.0))

        assertEquals(52.0, repo.latestBms(id)!!.voltageV!!, 1e-6)
        val hours = repo.bms(id, start, start.plusSeconds(3 * 3600), maxPoints = 3)
        assertEquals(2, hours.size)
        val first = hours.first()
        assertEquals(53.5, first.voltageV!!, 1e-6)
        assertEquals(99, first.soc)
        assertEquals(listOf(24.8, 24.0), first.cellTempsC.map { Math.round(it * 10) / 10.0 })
        assertEquals(listOf(3380, 3370), first.cellsMv)
        assertEquals(3, first.warningCode)
        assertTrue(hours.last().cellsMv.isEmpty())
        assertEquals(24.5, repo.samples(id, start, start.plusSeconds(3600), 1).single().temperatureC!!, 1e-6)
    }

    @Test
    fun eventsAreStoredNewestFirst() {
        val id = "event-test"
        repo.upsertDevice(id, "Events", "Venus E 3.0", null, null)
        repo.insertEvent(id, Instant.parse("2026-11-14T10:00:00Z"), "LowBattery", "warning", "low", "20%")
        repo.insertEvent(id, Instant.parse("2026-11-14T11:00:00Z"), "BatteryRecovered", "info", "ok", "25%")
        repo.insertEvent(null, Instant.parse("2026-11-14T12:00:00Z"), "battery-incident", "warning", "restart", "details")
        assertEquals(listOf("BatteryRecovered", "LowBattery"), repo.events(id, 10).map { it.kind })
        assertEquals("battery-incident", repo.events(null, 1).single().kind)
    }
}

/** Against a real TimescaleDB in Docker; skipped where Docker isn't available. */
class PostgresHistoryTest : HistoryContract() {
    override val repo get() = TestDatabase.repository()
}

class SqliteHistoryTest : HistoryContract() {
    override val repo: HistoryRepository =
        SqliteHistoryRepository("jdbc:sqlite:${Files.createTempDirectory("history").resolve("history.db")}")
}
