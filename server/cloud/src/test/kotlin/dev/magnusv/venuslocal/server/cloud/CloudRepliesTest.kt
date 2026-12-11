package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class CloudRepliesTest {
    private val utc = ZonedDateTime.of(2026, 8, 25, 20, 5, 42, 0, ZoneId.of("UTC"))

    /** Captured from eu.hamedata.com on 2026-08-25 (Marstek-offline-endpoint, src/server.cjs). */
    @Test fun `time reply matches the real cloud byte for byte`() {
        val body = CloudReplies.timeBody(utc.withZoneSameInstant(ZoneId.of("Europe/Berlin")))
        val expected =
            "HTTP/1.1 200 OK\r\n" +
                "Date: Tue, 25 Aug 2026 20:05:42 GMT\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Connection: keep-alive\r\n" +
                "Trace-Id: 1439e17e1325cf18e7cffa2adba9ea8d\r\n" +
                "\r\n" +
                "1d\r\n_2026_08_25_22_05_42_04_0_0_0\r\n0\r\n\r\n"
        assertEquals(expected, String(CloudReplies.time(body, utc, "1439e17e1325cf18e7cffa2adba9ea8d"), Charsets.ISO_8859_1))
    }

    @Test fun `upload reply carries code 0 and the gateway headers in order`() {
        val text = String(CloudReplies.uploadAccepted(utc, "t", "r"), Charsets.ISO_8859_1)
        val headerOrder = text.substringBefore("\r\n\r\n").lines().drop(1).map { it.substringBefore(':') }
        assertEquals(
            listOf(
                "Date", "Content-Type", "Transfer-Encoding", "Connection", "Trace-Id", "vary",
                "Access-Control-Allow-Credentials", "X-Kong-Upstream-Latency", "X-Kong-Proxy-Latency", "Via",
                "X-Kong-Request-Id", "Strict-Transport-Security",
            ),
            headerOrder,
        )
        assert(text.endsWith("2a\r\n${CloudReplies.UPLOAD_OK}\r\n0\r\n\r\n"))
    }

    /** Firmware up to 149 keeps a plain-HTTP report in its buffer unless "de" is non-zero. */
    @Test fun `legacy report reply tells the firmware to drop the record`() {
        val text = String(CloudReplies.legacyReportAccepted(utc, "t"), Charsets.ISO_8859_1)
        assert(text.endsWith("2e\r\n{\"code\":1,\"show\":0,\"msg\":\"ok\",\"data\":{\"de\":1}}\r\n0\r\n\r\n")) { text }
    }
}

class TelemetryLogTest {
    @Test fun `redacts account email and tokens but keeps device id`() {
        val path = "/ems/api/v1/getDeviceList?mailbox=a%40b.c&token=eyJhbG&devid=6422"
        assertEquals("/ems/api/v1/getDeviceList?mailbox=REDACTED&token=REDACTED&devid=6422", TelemetryLog.redact(path))
    }

    @Test fun `paths without query are untouched`() {
        assertEquals("/app/neng/getDateInfoeu.php", TelemetryLog.redact("/app/neng/getDateInfoeu.php"))
    }
}
