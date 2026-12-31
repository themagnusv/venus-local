package dev.magnusv.venuslocal.server.hub.api

import dev.magnusv.venuslocal.server.LogBuffer
import dev.magnusv.venuslocal.server.cloud.BackupStore
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.TestDatabase
import dev.magnusv.venuslocal.server.hub.db.BmsSample
import dev.magnusv.venuslocal.server.hub.db.Sample
import dev.magnusv.venuslocal.server.api.ServerSettings
import dev.magnusv.venuslocal.server.hub.db.SqliteHistoryRepository
import dev.magnusv.venuslocal.server.hub.peer.PeerJoin
import dev.magnusv.venuslocal.server.hub.peer.PeerLink
import dev.magnusv.venuslocal.server.hub.peer.PeerSeal
import io.ktor.client.statement.bodyAsBytes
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

    @Test
    fun changesAreRefusedWhileTheBatteryIsOnTheOtherServer() = testApplication {
        val role = PairRole(paired = true)
        role.peerSays(answeredMillisAgo = 1_000, winsTie = false)
        application { with(HubApi(repo, zone, auth = null, role = role)) { module() } }
        fun post() = runBlocking { client.post("/api/v1/devices/x/mqtt") { contentType(ContentType.Application.Json); setBody("""{"payload":"cd=59,led=0"}""") }.status }
        assertEquals(HttpStatusCode.Conflict, post())
        assertEquals(HttpStatusCode.OK, client.get("/api/v1/devices").status)
        // It came here: the request goes on (and finds no broker in this test).
        role.answered()
        assertEquals(HttpStatusCode.NotFound, post())
    }

    @Test
    fun theOtherServerNeedsItsSecretNotThePassword() = testApplication {
        val dir = Files.createTempDirectory("peer")
        SqliteHistoryRepository("jdbc:sqlite:${dir.resolve("history.db")}").use { store ->
            val link = PeerLink("http://127.0.0.1:1", "0123456789abcdef", store, PairRole(paired = true), null, dir, "test", {})
            application { with(HubApi(store, zone, auth = ApiAuth("secret", null), peer = link)) { module() } }
            val seal = PeerSeal("0123456789abcdef")
            val question = seal.sealRequest("""{"v":1,"server":"other"}""".toByteArray())
            val answer = client.post(PeerLink.PATH) { setBody(question) }
            assertEquals(HttpStatusCode.OK, answer.status)
            assertTrue(seal.openReply(answer.bodyAsBytes(), question)!!.decodeToString().contains("\"version\":\"test\""))
            assertEquals(HttpStatusCode.Forbidden, client.post(PeerLink.PATH) { setBody(ByteArray(100)) }.status)
            assertEquals(HttpStatusCode.PayloadTooLarge, client.post(PeerLink.PATH) { setBody(ByteArray(PeerLink.MAX_REQUEST + 1)) }.status)
            assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/devices").status)
            // A search, which has no password, can tell that the two belong together.
            assertTrue(client.get("/api/v1/health").bodyAsText().contains("\"peer\":\"http://127.0.0.1:1\""))
        }
    }

    @Test
    fun aSecondMachineJoinsWithTheCodeAndNoPassword() = testApplication {
        val data = Files.createTempDirectory("join")
        val certs = Files.createTempDirectory("certs")
        listOf("server.p12", "mqtt-cert.pem", "mqtt-key.pem").forEach { Files.writeString(certs.resolve(it), it) }
        application { with(HubApi(repo, zone, auth = ApiAuth("secret", null), join = PeerJoin(data, certs, {}, env = { emptyMap() }))) { module() } }
        val code = "00112233445566778899aabbccddeeff"
        val question = PeerSeal(code).sealRequest("""{"address":"192.168.0.11"}""".toByteArray())
        // 403 also tells the installer that this version can take a second server in.
        assertEquals(HttpStatusCode.Forbidden, client.post(PeerJoin.PATH) { setBody(question) }.status)
        Files.writeString(data.resolve("peer-invite"), "CODE=$code\nEXPIRES=99999999999\nPEER_SECRET=s\n")
        assertEquals(HttpStatusCode.OK, client.post(PeerJoin.PATH) { setBody(question) }.status)
        assertEquals(HttpStatusCode.Forbidden, client.post(PeerJoin.PATH) { setBody(question) }.status)
        assertEquals(HttpStatusCode.PayloadTooLarge, client.post(PeerJoin.PATH) { setBody(ByteArray(PeerJoin.MAX_REQUEST + 1)) }.status)
    }

    @Test
    fun withoutASecondServerThereIsNoSuchRoute() = testApplication {
        application { with(HubApi(repo, zone, auth = null)) { module() } }
        assertEquals(HttpStatusCode.NotFound, client.post(PeerLink.PATH) { setBody(ByteArray(100)) }.status)
    }

    @Test
    fun settingsAndPasswordFromTheOtherServerCountAtOnce() {
        val dir = Files.createTempDirectory("reload")
        val (mine, theirs) = listOf("a", "b").map { ApiAuth(null, null, dir.resolve("$it-sessions"), dir.resolve("$it-password")) }
        theirs.setPassword("the new password")
        val session = (mine.setPassword("the old password") as ApiAuth.SetPassword.Ok).session
        Files.copy(dir.resolve("b-password"), dir.resolve("a-password"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        mine.reloadPassword()
        assertTrue(mine.bearerOk("Bearer the new password") && !mine.bearerOk("Bearer the old password") && !mine.sessionOk(session))

        val file = dir.resolve("settings.json")
        val settings = ServerSettings(file, null) { if (it == "NTFY_TOKEN") "from env" else null }
        ServerSettings(file, null).setValues(mapOf("NTFY_URL" to "https://ntfy.example/x", "NTFY_TOKEN" to "other"))
        ServerSettings(file, null).setEnabled("telegram", false)
        assertEquals(setOf("NTFY_URL", "telegram"), settings.reload())
        assertEquals("https://ntfy.example/x" to "from env", settings.value("NTFY_URL") to settings.value("NTFY_TOKEN"))
    }
}
