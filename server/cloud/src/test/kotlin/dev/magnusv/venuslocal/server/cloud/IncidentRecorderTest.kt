package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class IncidentRecorderTest {
    /** The debug log around the restart at 21:37 on 2026-11-21 (local API polled every second). */
    private val log = javaClass.getResource("/incidents/restart-2026-11-21T2137.jsonl")!!.readText().lines().filter { it.isNotBlank() }

    @Test fun `a restart is noticed and explained from the log`() {
        val dir = Files.createTempDirectory("incidents")
        val got = CompletableFuture<IncidentRecorder.Incident>()
        val recorder = IncidentRecorder(dir, {}, { got.complete(it) }, after = Duration.ofMillis(200))
        log.forEach(recorder::consume)
        val incident = got.get(5, TimeUnit.SECONDS)

        assertEquals("Battery restarted", incident.title)
        assertEquals("2026-11-21T21-37-28", incident.id)
        val s = incident.summary
        assertTrue(s, s.contains("**Last answer:** 21:36:29"))
        assertTrue(s, s.contains("**Restarted:** yes (startup time request at 21:37:14"))
        assertTrue(s, s.contains("reconnected to the broker while its old session was still open"))
        assertTrue(s, s.contains("grd_t=4"))
        assertTrue(s, s.contains("- Commands to the battery over MQTT: none"))
        assertTrue(Files.readString(incident.folder.resolve("summary.md")) == s)
        assertTrue(Files.readAllLines(incident.folder.resolve("log.jsonl")).size > 50)
    }

    @Test fun `a battery that only goes quiet is recorded once, as silent`() {
        val dir = Files.createTempDirectory("incidents")
        val got = mutableListOf<IncidentRecorder.Incident>()
        val recorder = IncidentRecorder(dir, {}, { synchronized(got) { got += it } }, after = Duration.ofMillis(200))
        val status = """{"ts":"2026-11-22T01:00:00Z","kind":"mqtt-msg","remote":"broker","topic":"marstek_energy/VNSE3-0/device/x/ctrl","payload":"cd=1,grd_t=6,cel_c=100"}"""
        recorder.consume(status)
        recorder.consume("""{"ts":"2026-11-22T01:00:00.1Z","kind":"mqtt-answered","remote":"hub"}""")
        (1..6).forEach { recorder.consume("""{"ts":"2026-11-22T01:00:${15 * it}Z","kind":"mqtt-unanswered","remote":"hub"}""".replace(":90Z", ":59Z")) }
        Thread.sleep(800)
        assertEquals(1, got.size)
        assertEquals("Battery stopped answering", got[0].title)
        assertTrue(got[0].summary, got[0].summary.contains("no startup time request seen"))
    }

    @Test fun `silence on a server the battery isn't on is no incident`() {
        val got = mutableListOf<IncidentRecorder.Incident>()
        val role = PairRole(paired = true)
        val recorder = IncidentRecorder(Files.createTempDirectory("incidents"), {}, { synchronized(got) { got += it } }, after = Duration.ofMillis(200), role = role)
        fun silent(times: Int) = repeat(times) { recorder.consume("""{"ts":"2026-11-22T01:00:0${it}Z","kind":"mqtt-unanswered","remote":"hub"}""") }
        silent(8)
        // It was here, went quiet, and turned up on the other server before the evidence was saved.
        role.answered()
        silent(4)
        Thread.sleep(50)
        role.peerSays(answeredMillisAgo = 0, winsTie = false)
        Thread.sleep(600)
        assertEquals(0, got.size)
        role.answered()
        recorder.consume("""{"ts":"2026-11-22T01:00:10Z","kind":"mqtt-answered","remote":"hub"}""")
        silent(4)
        Thread.sleep(600)
        assertEquals(1, got.size)
    }
}
