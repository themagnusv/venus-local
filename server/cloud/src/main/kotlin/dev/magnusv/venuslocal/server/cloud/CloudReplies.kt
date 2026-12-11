package dev.magnusv.venuslocal.server.cloud

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.security.SecureRandom
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.HexFormat
import java.util.Locale

/**
 * Replies for the battery's cloud endpoints, reproduced byte for byte.
 *
 * The firmware rejects functionally equivalent replies that differ in header set or order; only a
 * reply shaped exactly like the real cloud's drains its telemetry backlog (which otherwise makes it
 * reset its network chip every 15–30 min). Captures and analysis: sphings79/Marstek-offline-endpoint
 * (MIT), its docs/HOW-WE-FOUND-IT.md. Do not "simplify" these into a generic HTTP library response.
 */
object CloudReplies {
    private val httpDate = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
    private val random = SecureRandom()

    /** Trailing fields of the real time reply; constant across calls, meaning unknown, mirrored verbatim. */
    const val TIME_SUFFIX = "04_0_0_0"

    /** `_2026_08_25_22_05_42_04_0_0_0`: the device reads fixed offsets after the first underscore. */
    fun timeBody(now: ZonedDateTime): String =
        "_%04d_%02d_%02d_%02d_%02d_%02d_%s".format(now.year, now.monthValue, now.dayOfMonth, now.hour, now.minute, now.second, TIME_SUFFIX)

    fun time(body: String, nowUtc: ZonedDateTime, traceId: String = traceId()): ByteArray =
        raw("text/html; charset=utf-8", body, nowUtc, traceId)

    /** `"code":0` is what the firmware's success check looks for; the rest mirrors the real gateway. */
    fun uploadAccepted(nowUtc: ZonedDateTime, traceId: String = traceId(), requestId: String = traceId()): ByteArray =
        raw("application/json", UPLOAD_OK, nowUtc, traceId, kongHeaders(requestId))

    /**
     * The real cloud's answer to a plain-HTTP telemetry report (firmware up to 149). The firmware drops
     * the record from its buffer only when the number after `"de":` is non-zero; otherwise it resends
     * it about once a minute, and the growing backlog makes Control 148 hang and restart.
     * Body as documented by marsrelay (MIT) from the real cloud.
     */
    fun legacyReportAccepted(nowUtc: ZonedDateTime, traceId: String = traceId()): ByteArray =
        raw("application/json", LEGACY_REPORT_OK, nowUtc, traceId)

    /**
     * Generic success for the plain-HTTP API on eu.hamedata.com (firmware 148: telemetry reports,
     * backup-config fetches). Same host and framing as the time endpoint, so no gateway headers.
     * The exact real reply for these hasn't been captured; the firmware family checks for
     * `"code":0`, and without a success the device retries every ~12 s indefinitely.
     */
    fun apiSuccess(nowUtc: ZonedDateTime, traceId: String = traceId()): ByteArray =
        raw("application/json", UPLOAD_OK, nowUtc, traceId)

    /**
     * A stored configuration backup, for firmware 148's `backup-configs` fetch. The vendor cloud's
     * reply for a device that has a backup hasn't been captured; this follows its usual
     * `code`/`message`/`data` envelope and returns the backup as the vendor app uploaded it.
     */
    fun backup(devid: String, content: String, nowUtc: ZonedDateTime, traceId: String = traceId()): ByteArray {
        val body = buildJsonObject {
            put("code", 0)
            put("message", "success")
            putJsonObject("data") {
                put("devid", devid)
                put("content", content)
            }
        }.toString()
        return raw("application/json", body.toByteArray(Charsets.UTF_8), nowUtc, traceId)
    }

    /** Headers alone end in CRLF CRLF, which satisfies the device's receive loop. */
    fun notFound(nowUtc: ZonedDateTime): ByteArray = (
        "HTTP/1.1 404 Not Found\r\n" +
            "Content-Length: 0\r\n" +
            "Date: ${httpDate.format(nowUtc)}\r\n" +
            "Connection: keep-alive\r\n" +
            "\r\n"
        ).toByteArray(Charsets.ISO_8859_1)

    const val UPLOAD_OK = """{"code":0,"message":"success","data":null}"""
    const val LEGACY_REPORT_OK = """{"code":1,"show":0,"msg":"ok","data":{"de":1}}"""

    internal fun raw(contentType: String, body: String, nowUtc: ZonedDateTime, traceId: String, extraHeaders: String = ""): ByteArray =
        raw(contentType, body.toByteArray(Charsets.ISO_8859_1), nowUtc, traceId, extraHeaders)

    internal fun raw(contentType: String, content: ByteArray, nowUtc: ZonedDateTime, traceId: String, extraHeaders: String = ""): ByteArray {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Date: ${httpDate.format(nowUtc)}\r\n" +
            "Content-Type: $contentType\r\n" +
            "Transfer-Encoding: chunked\r\n" +
            "Connection: keep-alive\r\n" +
            "Trace-Id: $traceId\r\n" +
            extraHeaders +
            "\r\n"
        return head.toByteArray(Charsets.ISO_8859_1) +
            "${content.size.toString(16)}\r\n".toByteArray(Charsets.ISO_8859_1) +
            content +
            "\r\n0\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
    }

    /** The upload host sits behind a Kong gateway that adds these on top of the time host's headers. */
    internal fun kongHeaders(requestId: String) =
        "vary: Origin\r\n" +
            "Access-Control-Allow-Credentials: true\r\n" +
            "X-Kong-Upstream-Latency: 2\r\n" +
            "X-Kong-Proxy-Latency: 0\r\n" +
            "Via: 1.1 kong/3.9.1\r\n" +
            "X-Kong-Request-Id: $requestId\r\n" +
            "Strict-Transport-Security: max-age=31536000; includeSubDomains\r\n"

    fun traceId(): String = HexFormat.of().formatHex(ByteArray(16).also(random::nextBytes))
}
