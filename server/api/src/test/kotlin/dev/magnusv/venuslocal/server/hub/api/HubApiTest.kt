package dev.magnusv.venuslocal.server.hub.api

import dev.magnusv.venuslocal.server.LogBuffer
import dev.magnusv.venuslocal.server.cloud.BackupStore
import dev.magnusv.venuslocal.server.hub.TestDatabase
import dev.magnusv.venuslocal.server.hub.db.BmsSample
import dev.magnusv.venuslocal.server.hub.db.Sample
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import dev.magnusv.venuslocal.server.api.auth.ApiAuth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

/** Runs against a real TimescaleDB in Docker; skipped where Docker isn't available. */
class HubApiTest {
    private val zone = ZoneId.of("Europe/Kyiv")
    private val repo get() = TestDatabase.repository()

    @Test
    fun apiServesStatisticsAndChecksTheToken() = testApplication {
        val id = "api-test"
        repo.upsertDevice(id, "Api", "Venus E 3.0", null, null)
        val start = Instant.parse("2026-11-13T10:00:00Z")
        for (i in 0..120) repo.insertSample(Sample(id, start.plusSeconds(i * 30L), soc = 50, gridW = -500))
        application { with(HubApi(repo, zone, auth = ApiAuth("secret", null))) { module() } }

        assertEquals(HttpStatusCode.OK, client.get("/api/v1/health").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/devices").status)

        val energy = client.get("/api/v1/devices/$id/energy?period=day&date=2026-11-13") { header("Authorization", "Bearer secret") }
        assertEquals(HttpStatusCode.OK, energy.status)
        assertTrue(energy.bodyAsText(), energy.bodyAsText().contains("\"gridInWh\":500"))

        val bad = client.get("/api/v1/devices/$id/energy?period=week") { header("Authorization", "Bearer secret") }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
    }

    @Test
    fun apiBringsTheStoredBackupInLineWithTheBattery() = testApplication {
        val devid = "123456789012345678901234"
        val backups = BackupStore(Files.createTempDirectory("backups"))
        application { with(HubApi(repo, zone, auth = null, backups = backups)) { module() } }

        fun post(body: String) = runBlocking {
            client.post("/api/v1/backups/$devid") { contentType(ContentType.Application.Json); setBody(body) }
        }

        assertEquals(HttpStatusCode.NotFound, post("""{"fields":{"wm":"0"}}""").status)
        backups.save(devid, "time=1;wm=1;nm=9,bt=00:00,et=23:59,wk=127,vv=-1700,as=1;ws=Home;wp=s3cret;dv=88")

        val ok = post("""{"fields":{"wm":"0","nm.9":"bt=00:00,et=23:59,wk=127,vv=-1700,as=0","dv":"88"}}""")
        assertEquals(HttpStatusCode.OK, ok.status)
        assertTrue(ok.bodyAsText(), ok.bodyAsText().contains(""""changed":["wm","nm.9"]"""))
        val stored = backups.load(devid)!!
        assertTrue(stored, stored.contains(";wm=0;nm=9,bt=00:00,et=23:59,wk=127,vv=-1700,as=0;ws=Home;wp=s3cret;dv=88"))

        assertEquals(HttpStatusCode.BadRequest, post("""{"fields":{"wp":"other"}}""").status)
        assertTrue(backups.load(devid)!!.contains("wp=s3cret"))
    }

    @Test
    fun bmsReadingsAreAveragedPerBucketAndIndex() = testApplication {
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

        application { with(HubApi(repo, zone, auth = null)) { module() } }
        val latest = client.get("/api/v1/devices/$id/bms/latest").bodyAsText()
        assertTrue(latest, latest.contains("\"voltageV\":52.0"))
        assertEquals(HttpStatusCode.NotFound, client.get("/api/v1/devices/nothing/bms/latest").status)
        val history = client.get("/api/v1/devices/$id/bms?from=$start&to=${start.plusSeconds(3 * 3600)}&points=10").bodyAsText()
        assertTrue(history, history.contains("\"cellTempsC\":[24.8,24.0]") && history.contains("\"cellsMv\":[3380,3370]"))
    }

    @Test
    fun apiServesTheLogBehindTheToken() = testApplication {
        val log = LogBuffer().apply { add("hub: one"); add("mqtt   topic cd=1"); add("https TIME") }
        application { with(HubApi(repo, zone, auth = ApiAuth("secret", null), logs = log)) { module() } }
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/log").status)
        val page = client.get("/api/v1/log?after=1&limit=1") { header("Authorization", "Bearer secret") }.bodyAsText()
        assertTrue(page, page.contains("\"seq\":2,") && page.contains("\"source\":\"mqtt\"") && page.endsWith("\"next\":2}"))
    }
}
