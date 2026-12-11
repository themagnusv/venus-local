package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.concurrent.thread

class CaptureTest {
    private val genuine = ("HTTP/1.1 200 OK\r\nDate: Tue, 25 Aug 2026 20:05:42 GMT\r\nContent-Type: application/json\r\n" +
        "Transfer-Encoding: chunked\r\nX-Real: 1\r\n\r\n0b\r\n{\"code\":0}\n\r\n0\r\n\r\n").toByteArray(Charsets.ISO_8859_1)

    @Test fun `fetches the genuine reply verbatim`() {
        ServerSocket(0).use { fake ->
            thread(isDaemon = true) {
                fake.accept().use { s ->
                    HttpRequestReader(s.getInputStream()).next()
                    s.getOutputStream().write(genuine)
                    s.getOutputStream().flush()
                    Thread.sleep(300) // keep-alive: the fetcher must stop on a complete reply, not on close
                }
            }
            val request = HttpRequest("GET", "/external-services/api/v1/devices/backup-configs?devid=1", mapOf("host" to "eu.hamedata.com"), ByteArray(0))
            val got = UpstreamFetcher("127.0.0.1", fake.localPort, timeoutMillis = 2_000).fetch(request)
            assertEquals(String(genuine, Charsets.ISO_8859_1), String(got!!, Charsets.ISO_8859_1))
        }
    }

    @Test fun `unreachable upstream yields null`() {
        val port = ServerSocket(0).use { it.localPort }
        val request = HttpRequest("GET", "/x", emptyMap(), ByteArray(0))
        assertNull(UpstreamFetcher("127.0.0.1", port, timeoutMillis = 500).fetch(request))
    }

    @Test fun `replay refreshes only the date`() {
        val now = ZonedDateTime.of(2026, 11, 14, 11, 0, 0, 0, ZoneOffset.UTC)
        val replayed = String(CaptureStore.replay(genuine, now), Charsets.ISO_8859_1)
        assertTrue(replayed.contains("Date: Sat, 14 Nov 2026 11:00:00 GMT\r\n"))
        assertEquals(String(genuine, Charsets.ISO_8859_1).substringAfter("GMT\r\n"), replayed.substringAfter("GMT\r\n"))
    }

    @Test fun `store round trip and unknown keys`() {
        val store = CaptureStore(Files.createTempDirectory("cap"))
        assertNull(store.load(Capturable.BackupConfigs))
        store.save(Capturable.BackupConfigs, genuine)
        assertEquals(genuine.size, store.load(Capturable.BackupConfigs)!!.size)
        assertEquals(setOf(Capturable.BackupConfigs), Capturable.parse("backup-configs, nonsense"))
    }

    @Test fun `status of a raw reply`() {
        assertEquals(200, UpstreamFetcher.status(genuine))
        assertEquals(429, UpstreamFetcher.status("HTTP/1.1 429 Too Many Requests\r\n\r\n".toByteArray()))
        assertNull(UpstreamFetcher.status("garbage".toByteArray()))
    }

    @Test fun `a rate-limited upstream reply is not stored and the next request passes through`() {
        val limited = "HTTP/1.1 429 Too Many Requests\r\nContent-Length: 2\r\n\r\n{}".toByteArray(Charsets.ISO_8859_1)
        val upstreamReplies = ArrayDeque(listOf(limited, genuine))
        ServerSocket(0).use { fake ->
            thread(isDaemon = true) {
                while (upstreamReplies.isNotEmpty()) {
                    fake.accept().use { s ->
                        HttpRequestReader(s.getInputStream()).next()
                        s.getOutputStream().write(upstreamReplies.removeFirst())
                        s.getOutputStream().flush()
                    }
                }
            }
            val dir = Files.createTempDirectory("cap")
            val store = CaptureStore(dir.resolve("captured"))
            val server = ServerSocket(0)
            CloudEndpoint(
                "http ", server, TelemetryLog(dir), ZoneId.of("UTC"), timeLocal = false, answerTime = true,
                captures = store, capture = setOf(Capturable.BackupConfigs),
                upstream = UpstreamFetcher("127.0.0.1", fake.localPort, timeoutMillis = 2_000), console = {},
            ).start()

            fun ask(): String = Socket("127.0.0.1", server.localPort).use { s ->
                s.soTimeout = 5_000
                s.getOutputStream().write("GET /external-services/api/v1/devices/backup-configs?devid=1&latest=true HTTP/1.1\r\nHost: eu.hamedata.com\r\n\r\n".toByteArray())
                val head = StringBuilder()
                val input = s.getInputStream()
                while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                head.lineSequence().first()
            }

            assertEquals("HTTP/1.1 200 OK", ask()) // local fallback, not the 429
            assertNull(store.load(Capturable.BackupConfigs))
            assertEquals("HTTP/1.1 200 OK", ask())
            assertEquals(genuine.size, store.load(Capturable.BackupConfigs)!!.size)
            server.close()
        }
    }
}
