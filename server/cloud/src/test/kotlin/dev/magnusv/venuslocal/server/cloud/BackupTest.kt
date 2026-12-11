package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.ZoneId

class BackupTest {
    private val devid = "123456789012345678901234"
    private val content = "time=1794744711894;wm=1;nm=9,bt=00:00,et=23:59,wk=127,vv=-1700,as=1;ws=Home;wp=s3cret;dv=88"
    private val upload = """{"devid":"$devid","content":"$content"}"""

    @Test fun `store keeps the backup verbatim and owner-readable only`() {
        val dir = Files.createTempDirectory("backups")
        val store = BackupStore(dir)
        assertNull(store.load(devid))
        store.save(devid, content)
        assertEquals(content, store.load(devid))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir.resolve("$devid.txt"))))
        assertNull(store.load("../../etc/passwd"))
    }

    @Test fun `upload and fetch parsing`() {
        assertEquals(devid to content, BackupStore.parseUpload(upload.toByteArray()))
        assertNull(BackupStore.parseUpload("""{"devid":"../x","content":"a"}""".toByteArray()))
        assertNull(BackupStore.parseUpload("not json".toByteArray()))
        assertEquals(devid, BackupStore.deviceOf("/external-services/api/v1/devices/backup-configs?devid=$devid&latest=true"))
    }

    @Test fun `the battery gets the backup the app uploaded, and the log never shows the password`() {
        val dir = Files.createTempDirectory("cloud")
        val server = ServerSocket(0)
        CloudEndpoint(
            "http ", server, TelemetryLog(dir), ZoneId.of("UTC"), timeLocal = false, answerTime = true,
            backups = BackupStore(dir.resolve("backups")), console = {},
        ).start()

        val fetch = "GET /external-services/api/v1/devices/backup-configs?devid=$devid&latest=true HTTP/1.1\r\nHost: eu.hamedata.com\r\n\r\n"
        assertFalse(exchange(server, fetch).contains(content)) // nothing stored yet: generic answer

        val post = "POST /external-services/api/v2/devices/backup-configs HTTP/1.1\r\nHost: eu.hamedata.com\r\n" +
            "Content-Type: application/json\r\nContent-Length: ${upload.length}\r\n\r\n$upload"
        assertTrue(exchange(server, post).startsWith("HTTP/1.1 200 OK"))

        val reply = exchange(server, fetch)
        assertTrue(reply.contains(""""code":0"""))
        assertTrue(reply.contains(""""devid":"$devid""""))
        assertTrue(reply.contains(""""content":"$content""""))
        assertFalse(logText(dir).contains("s3cret"))
        server.close()
    }

    @Test fun `log masking`() {
        assertEquals("ws=Home;wp=REDACTED;dv=88", TelemetryLog.redactBody("ws=Home;wp=s3cret;dv=88"))
        assertEquals("/ems-agent/v1/device/users/REDACTED/orders", TelemetryLog.redact("/ems-agent/v1/device/users/me@example.com/orders"))
        assertEquals("/x?token=REDACTED&a=1", TelemetryLog.redact("/x?token=abc&a=1"))
    }

    /** Sends one request and returns the reply, read until its chunked body ends. */
    private fun exchange(server: ServerSocket, request: String): String = Socket("127.0.0.1", server.localPort).use { s ->
        s.soTimeout = 5_000
        s.getOutputStream().write(request.toByteArray())
        val reply = StringBuilder()
        val input = s.getInputStream()
        while (!reply.endsWith("\r\n0\r\n\r\n") && !(reply.startsWith("HTTP/1.1 404") && reply.endsWith("\r\n\r\n"))) {
            val c = input.read()
            if (c < 0) break
            reply.append(c.toChar())
        }
        reply.toString()
    }

    private fun logText(dir: Path): String = Files.list(dir).use { files ->
        files.filter { it.fileName.toString().endsWith(".jsonl") }.map(Files::readString).toList().joinToString("\n")
    }

    @Test fun `patching keeps everything it doesn't own byte for byte`() {
        val before = "time=1;wm=1;nm=0,bt=00:00,et=00:00,wk=0,vv=0,as=0;nm=9,bt=00:00,et=23:59,wk=127,vv=-1700,as=1;bl=1;ws=Home;wp=a=b!;dv=88"
        val patched = BackupStore.patch(before, mapOf("nm.9" to "bt=00:00,et=23:59,wk=127,vv=-1700,as=0", "dv" to "80", "po" to "30000"), nowMillis = 42)
        assertEquals("time=42;wm=1;nm=0,bt=00:00,et=00:00,wk=0,vv=0,as=0;nm=9,bt=00:00,et=23:59,wk=127,vv=-1700,as=0;bl=1;ws=Home;wp=a=b!;dv=80", patched.content)
        assertEquals(listOf("nm.9", "dv"), patched.changed)
        assertEquals(listOf("po"), patched.missing)
        // Nothing different: the backup, its time included, stays as it was.
        assertEquals(before, BackupStore.patch(before, mapOf("wm" to "1"), nowMillis = 42).content)
    }

    @Test fun `only known fields with well-formed values can be set`() {
        assertTrue(BackupStore.accepts("nm.3", "bt=06:00,et=08:30,wk=31,vv=800,as=1"))
        assertFalse(BackupStore.accepts("wp", "anything"))
        assertFalse(BackupStore.accepts("ws", "Home"))
        assertFalse(BackupStore.accepts("dv", "88;wp=x"))
        assertFalse(BackupStore.accepts("nm.10", "bt=06:00,et=08:30,wk=31,vv=800,as=1"))
    }
}

