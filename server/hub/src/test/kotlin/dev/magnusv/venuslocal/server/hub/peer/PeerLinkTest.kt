package dev.magnusv.venuslocal.server.hub.peer

import com.sun.net.httpserver.HttpServer
import dev.magnusv.venuslocal.server.cloud.BackupStore
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.db.BmsSample
import dev.magnusv.venuslocal.server.hub.db.Sample
import dev.magnusv.venuslocal.server.hub.db.SqliteHistoryRepository
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.io.path.readText
import kotlin.io.path.writeText

class PeerLinkTest {
    private val id = "0a1b2c3de4f5"
    private val t0 = Instant.parse("2026-11-14T10:00:00Z")
    private val open = mutableListOf<Node>()

    /** One server: its store, its files and an HTTP port that can go away. */
    private inner class Node(val dir: Path = Files.createTempDirectory("peer"), port: Int = 0) {
        val repo = SqliteHistoryRepository("jdbc:sqlite:${dir.resolve("history.db")}")
        val role = PairRole(paired = true)
        val alerts = CopyOnWriteArrayList<Alert>()
        val taken = CopyOnWriteArrayList<String>()
        val gateway = MqttGateway({ _, _ -> }, {}, pollSeconds = 0, topicsFile = dir.resolve("mqtt-batteries.txt"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        lateinit var link: PeerLink
        @Volatile var tamper: (ByteArray) -> ByteArray = { it }
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext(PeerLink.PATH) { call ->
                val reply = runCatching { link.serve(call.requestBody.readBytes()) }.getOrElse { it.printStackTrace(); null }?.let(tamper)
                call.sendResponseHeaders(if (reply == null) 403 else 200, reply?.size?.toLong() ?: -1)
                reply?.let { call.responseBody.write(it) }
                call.close()
            }
        }.also { it.start() }
        val url = "http://127.0.0.1:${server.address.port}"

        fun linkTo(other: String, secret: String = SECRET, every: Long = 100, lost: Long = 600) = PeerLink(
            other, secret, repo, role, gateway, dir, "test", {}, { alerts += it }, fileTaken = { taken += it },
            everyMillis = every, lookMillis = 20, lostAfterMillis = lost,
        ).also { link = it }

        fun file(name: String, content: String, at: Instant): Path = dir.resolve(name).also {
            Files.createDirectories(it.parent)
            it.writeText(content)
            Files.setLastModifiedTime(it, FileTime.from(at))
        }

        fun close() { scope.cancel(); server.stop(0); repo.close() }
        init { open += this }
    }

    private fun pair(a: Node = Node(), b: Node = Node()): Pair<Node, Node> {
        a.linkTo(b.url); b.linkTo(a.url)
        return a to b
    }

    private fun Node.count() = repo.samplesFrom(id, Instant.EPOCH, 100_000).size
    private fun Node.record(n: Int, from: Instant = t0) = (0 until n).forEach { repo.insertSample(Sample(id, from.plusSeconds(it * 15L), soc = it % 100)) }

    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) { assertTrue("waited for: $what", System.currentTimeMillis() < end); Thread.sleep(20) }
    }

    @After fun close() = open.forEach { runCatching { it.close() } }

    @Test fun `a new server gets the whole history in pages, then only what is new`() {
        val main = Node().apply {
            repo.upsertDevice(id, "Garage", "Venus E 3.0", "192.168.0.101", 148)
            record(PeerLink.PAGE * 2 + 10)
            for (i in 0 until 30) repo.insertBms(BmsSample(id, t0.plusSeconds(i * 300L), voltageV = 53.0, cellsMv = listOf(3389)))
            repo.insertEvent(id, t0, "LowBattery", "warning", "low", "", mapOf("soc" to "20"))
            repo.insertEvent(null, t0, "battery-incident", "warning", "restart", "")
            gateway.learn(listOf("marstek_energy/VNSE3-0/App/a1B2c3D4e5F6g7H8i9J0k1L2/ctrl"))
        }
        val (_, spare) = pair(main)
        spare.link.pull()
        assertEquals(PeerLink.PAGE * 2 + 10, spare.count())
        assertEquals(30, spare.repo.bmsFrom(id, Instant.EPOCH, 100).size)
        assertEquals(2, spare.repo.events(null, 10).size)
        assertEquals("Garage", spare.repo.devices().single().name)
        assertEquals(setOf("a1B2c3D4e5F6g7H8i9J0k1L2"), spare.gateway.ids)
        assertTrue(spare.link.status().reachable && !spare.link.status().catchingUp)
        // And back: nothing is new to the first one.
        main.link.pull()
        assertEquals(PeerLink.PAGE * 2 + 10, main.count())
        assertEquals(2, main.repo.events(null, 10).size)
    }

    @Test fun `each server catches up on what the other one recorded alone`() {
        val (a, b) = pair()
        a.repo.upsertDevice(id, "Garage", "Venus E 3.0", null, 148)
        a.record(100)
        b.link.pull()
        val later = t0.plusSeconds(7200)
        b.record(200, later)
        b.repo.insertEvent(id, later, "GridLost", "info", "lost", "")
        a.link.pull()
        assertEquals(300, a.count())
        a.record(50, later.plusSeconds(7200))
        b.link.pull(); a.link.pull()
        assertEquals(350 to 350, a.count() to b.count())
        assertEquals(1, a.repo.events(id, 10).size)
        assertEquals(1, b.repo.events(id, 10).size)
    }

    @Test fun `it carries on from where it stopped, also after losing its history`() {
        val (a, b) = pair()
        a.repo.upsertDevice(id, "Garage", "Venus E 3.0", null, 148)
        a.record(PeerLink.PAGE * 2)
        // Broken off after the first page: the second answer never opens.
        var answers = 0
        a.tamper = { if (++answers == 2) ByteArray(40) else it }
        assertTrue(runCatching { b.link.pull() }.isFailure)
        assertEquals(PeerLink.PAGE, b.count())
        a.tamper = { it }
        b.linkTo(a.url).pull()
        assertEquals(PeerLink.PAGE * 2, b.count())
        // The history file is gone, the rest of the folder isn't.
        val lost = Node()
        Files.copy(b.dir.resolve("peer-state.json"), lost.dir.resolve("peer-state.json"))
        lost.linkTo(a.url).pull()
        assertEquals(PeerLink.PAGE * 2, lost.count())
    }

    @Test fun `names and removals go both ways`() {
        val (a, b) = pair()
        a.repo.upsertDevice(id, "Venus e4f5", "Venus E 3.0", null, 148)
        a.record(5)
        b.link.pull()
        b.repo.rename(id, "Garage")
        a.link.pull(); b.link.pull()
        assertEquals("Garage" to "Garage", a.repo.devices().single().name to b.repo.devices().single().name)
        b.repo.deleteDevice(id)
        a.link.pull(); b.link.pull()
        assertTrue(a.repo.devices().isEmpty() && b.repo.devices().isEmpty())
    }

    @Test fun `a server that just joined takes the settings and never replaces them, however new its own are`() {
        val old = Instant.parse("2026-06-01T10:00:00Z")
        val main = Node().apply {
            repo.upsertDevice(id, "Garage", "Venus E 3.0", null, 148)
            file("settings.json", "main", old)
        }
        val spare = Node().apply { file("settings.json", "made up at the start", Instant.now()); file("web-password", "own", Instant.now()) }
        pair(main, spare)
        main.link.pull()
        assertEquals("main", main.dir.resolve("settings.json").readText())
        spare.link.pull()
        assertEquals("main", spare.dir.resolve("settings.json").readText())
        assertEquals(listOf("settings.json"), spare.taken)
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(spare.dir.resolve("settings.json")))
        // From then on the newer one wins, whichever side it is on.
        spare.file("settings.json", "changed on the second", Instant.now())
        main.link.pull(); spare.link.pull()
        assertEquals("changed on the second", main.dir.resolve("settings.json").readText())
        assertEquals("changed on the second", spare.dir.resolve("settings.json").readText())
    }

    @Test fun `a changed backup is on the other server within a moment, not at the next round`() {
        val (a, b) = Node() to Node()
        val devid = "123456789012345678901234"
        a.repo.upsertDevice(id, "Garage", "Venus E 3.0", null, 148)
        a.linkTo(b.url, every = 60_000); b.linkTo(a.url, every = 60_000)
        a.link.start(a.scope); b.link.start(b.scope)
        until("first contact") { a.link.status().reachable && b.link.status().reachable && b.repo.devices().isNotEmpty() }
        BackupStore(a.dir.resolve("backups")).save(devid, "wm=1;ss=home;pw=secret;time=1")
        until("the backup") { BackupStore(b.dir.resolve("backups")).load(devid) == "wm=1;ss=home;pw=secret;time=1" }
        Thread.sleep(50)
        BackupStore(b.dir.resolve("backups")).update(devid, mapOf("wm" to "0"))
        until("the backup's change") { BackupStore(a.dir.resolve("backups")).load(devid)!!.startsWith("wm=0;") }
    }

    @Test fun `without the same secret nothing is said`() {
        val (a, b) = Node() to Node()
        a.repo.upsertDevice(id, "Garage", "Venus E 3.0", null, 148)
        a.linkTo(b.url); b.linkTo(a.url, secret = "another secret, long")
        assertNull(a.link.serve("hello".toByteArray()))
        assertTrue(runCatching { b.link.pull() }.exceptionOrNull()!!.message!!.contains("PEER_SECRET"))
        assertTrue(b.repo.devices().isEmpty())
        assertFalse(b.role.peerReachable)
        // Its own address by mistake.
        a.linkTo(a.url)
        assertTrue(runCatching { a.link.pull() }.exceptionOrNull()!!.message!!.contains("own address"))
    }

    @Test fun `a reply can't be used again and files go nowhere else`() {
        val seal = PeerSeal(SECRET)
        val (first, second) = seal.sealRequest("a".toByteArray()) to seal.sealRequest("a".toByteArray())
        val reply = seal.sealReply("yes".toByteArray(), first)
        assertEquals("yes", seal.openReply(reply, first)!!.decodeToString())
        assertNull(seal.openReply(reply, second))
        assertNull(seal.openRequest(reply))
        assertNull(PeerSeal("another secret, long").openRequest(first))
        for (bad in listOf("../x", "backups/../../x.txt", "/etc/passwd", "sessions.txt", "backups/a.txt", "captured/x/y.http", "history.db")) assertFalse(bad, PeerFiles.isShared(bad))
        val dir = Files.createTempDirectory("files")
        PeerFiles(dir).take(listOf(FileContent("../escaped.txt", 1, "eA==")))
        assertFalse(Files.exists(dir.resolveSibling("escaped.txt")))
    }

    @Test fun `the one left says once that the other is gone, and that it is back`() {
        val (a, b) = pair()
        val port = b.server.address.port
        a.link.start(a.scope)
        until("contact") { a.link.status().reachable }
        b.server.stop(0)
        until("the alert") { a.alerts.isNotEmpty() }
        Thread.sleep(900)
        assertEquals(listOf(AlertKind.OtherServerDown), a.alerts.map { it.kind })
        assertEquals("Server 127.0.0.1 doesn't answer", a.repo.events(null, 1).single().title)
        // Restarted meanwhile: it isn't said again.
        a.scope.cancel()
        val restarted = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        a.linkTo(b.url).start(restarted)
        Thread.sleep(900)
        assertEquals(1, a.alerts.size)
        val back = Node(port = port).apply { linkTo(a.url) }
        until("the return") { a.alerts.size == 2 }
        assertEquals(AlertKind.OtherServerBack, a.alerts.last().kind)
        restarted.cancel(); back.close()
    }

    private companion object { const val SECRET = "0123456789abcdef" }
}
