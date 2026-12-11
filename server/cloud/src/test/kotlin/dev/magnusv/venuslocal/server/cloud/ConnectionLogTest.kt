package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.time.ZoneId

/** The debug log holds the whole conversation: connection, request, our exact reply, and who closed it. */
class ConnectionLogTest {
    @Test fun `report, reply and close are all in the log`() {
        val dir = Files.createTempDirectory("cloud")
        val server = ServerSocket(0)
        CloudEndpoint("http ", server, TelemetryLog(dir), ZoneId.of("UTC"), timeLocal = false, answerTime = true, holdSeconds = 1, console = {}).start()

        Socket("127.0.0.1", server.localPort).use { s ->
            s.soTimeout = 5_000
            s.getOutputStream().write("GET /prod/api/v1/setVenusDReporting?v=abc HTTP/1.1\r\nHost: eu.hamedata.com\r\n\r\n".toByteArray())
            // Read until the server closes after its hold time.
            s.getInputStream().readBytes()
        }
        Thread.sleep(300)

        val lines = Files.list(dir).use { f -> f.toList() }.flatMap { Files.readAllLines(it) }
        val kinds = lines.map { Regex(""""kind":"([^"]+)"""").find(it)!!.groupValues[1] }
        assertEquals(listOf("conn-open", "api", "reply", "conn-close"), kinds)
        val reply = lines[2]
        assertTrue(reply, reply.contains(""""status":"HTTP/1.1 200 OK""""))
        assertTrue(reply, reply.contains("""\"de\":1""") || reply.contains(""""de":1"""))
        assertTrue(lines[3], lines[3].contains(""""by":"hold"""") && lines[3].contains(""""requests":"1""""))
        server.close()
    }
}
