package dev.magnusv.venuslocal.server.cloud

import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.time.Clock
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread

/**
 * Stands in for the vendor cloud on one port (plain HTTP or TLS).
 *
 * Connection handling mirrors what the firmware expects (see sphings79/Marstek-offline-endpoint,
 * its docs/HOW-WE-FOUND-IT.md): replies are written raw; the connection stays open (keep-alive) and is
 * closed cleanly 25 s after the last reply, past the device's own 20 s receive timeout. Never abort
 * a TLS connection early: the firmware then parses garbage and never drains its upload backlog.
 */
class CloudEndpoint(
    private val name: String,
    private val server: ServerSocket,
    private val log: TelemetryLog,
    private val zone: ZoneId,
    private val timeLocal: Boolean,
    private val answerTime: Boolean,
    private val answerLegacyApi: Boolean = true,
    private val captures: CaptureStore? = null,
    private val capture: Set<Capturable> = emptySet(),
    private val upstream: UpstreamFetcher? = null,
    private val backups: BackupStore? = null,
    /** How long a connection stays open after the last reply (the real cloud keeps it alive). */
    private val holdSeconds: Long = CLOSE_AFTER_SECONDS,
    private val clock: Clock = Clock.systemUTC(),
    private val console: (String) -> Unit = ::println,
) {
    private val connections = java.util.concurrent.atomic.AtomicLong()
    private val reaper = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "$name-reaper").apply { isDaemon = true } }

    fun start() = thread(name = "$name-accept", isDaemon = false) {
        console("$name listening on :${server.localPort}")
        while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: continue
            thread(name = "$name-${socket.inetAddress.hostAddress}", isDaemon = true) { serve(socket) }
        }
    }

    private fun serve(socket: Socket) {
        val remote = socket.inetAddress.hostAddress
        val conn = "$name#${connections.incrementAndGet()}"
        val openedAt = System.currentTimeMillis()
        var requests = 0
        var closedBy = "peer"
        var closer: ScheduledFuture<*>? = null
        log.record("conn-open", remote, null, mapOf("conn" to conn, "port" to socket.port.toString()))
        try {
            socket.soTimeout = IDLE_TIMEOUT_MILLIS
            (socket as? SSLSocket)?.let {
                it.startHandshake()
                log.record("tls", remote, null, mapOf("conn" to conn, "protocol" to it.session.protocol, "cipher" to it.session.cipherSuite))
            }
            val reader = HttpRequestReader(socket.getInputStream())
            val out = socket.getOutputStream()
            while (true) {
                val request = reader.next() ?: break
                requests++
                val reply = route(request, remote)
                try {
                    out.write(reply)
                    out.flush()
                } catch (e: Exception) {
                    log.record("reply-failed", remote, null, mapOf("conn" to conn, "path" to TelemetryLog.redact(request.path), "error" to (e.message ?: e.javaClass.simpleName)))
                    throw e
                }
                log.record("reply", remote, null, replyFields(conn, request, reply))
                closer?.cancel(false)
                closer = reaper.schedule({ closedBy = "hold"; runCatching { socket.close() } }, holdSeconds, TimeUnit.SECONDS)
            }
        } catch (e: java.net.SocketTimeoutException) {
            closedBy = "idle"
        } catch (e: SocketException) {
            // closed by us (reaper) or the peer
            if (closedBy == "peer") closedBy = "peer: ${e.message}"
        } catch (e: Exception) {
            closedBy = "error: ${e.message ?: e.javaClass.simpleName}"
            console("$name: connection from $remote failed: ${e.message}")
            log.record("error", remote, null, mapOf("endpoint" to name, "conn" to conn, "error" to (e.message ?: e.javaClass.simpleName)))
        } finally {
            if (closer == null) runCatching { socket.close() }
            log.record(
                "conn-close", remote, null,
                mapOf("conn" to conn, "by" to closedBy, "requests" to requests.toString(), "seconds" to "%.1f".format((System.currentTimeMillis() - openedAt) / 1000.0)),
            )
        }
    }

    /** Status line, size and (text) body of what we answered; bodies are redacted like requests. */
    private fun replyFields(conn: String, request: HttpRequest, reply: ByteArray): Map<String, String> {
        val text = reply.toString(Charsets.UTF_8)
        val head = text.substringBefore("\r\n\r\n")
        val body = text.substringAfter("\r\n\r\n", "")
        return mapOf(
            "conn" to conn,
            "path" to TelemetryLog.redact(request.path),
            "status" to head.substringBefore("\r\n"),
            "bytes" to reply.size.toString(),
            "answer" to TelemetryLog.redactBody(body).take(MAX_LOGGED_BODY),
        )
    }

    private fun route(request: HttpRequest, remote: String): ByteArray {
        val nowUtc = ZonedDateTime.now(clock).withZoneSameInstant(ZoneOffset.UTC)
        return when {
            backups != null && request.method == "POST" && BackupStore.UPLOAD_PATH.containsMatchIn(request.path) -> storeBackup(request, remote, nowUtc)
            backups != null && BackupStore.FETCH_PATH.containsMatchIn(request.path) && backupFor(request) != null -> {
                val devid = BackupStore.deviceOf(request.path)!!
                log.record("backup-served", remote, request)
                console("$name BACKUP ${request.path.withoutQuery()} from $remote (stored backup)")
                CloudReplies.backup(devid, backupFor(request)!!, nowUtc)
            }
            Capturable.entries.any { it.path.containsMatchIn(request.path) } && captures != null -> {
                val endpoint = Capturable.entries.first { it.path.containsMatchIn(request.path) }
                replayOrCapture(endpoint, request, remote, nowUtc)
            }
            UPLOAD_PATH.containsMatchIn(request.path) -> {
                log.record("upload", remote, request)
                console("$name ACCEPT ${request.method} ${request.path.withoutQuery()} from $remote (${request.body.size} B)")
                CloudReplies.uploadAccepted(nowUtc)
            }
            answerLegacyApi && LEGACY_REPORT.containsMatchIn(request.path) -> {
                log.record("api", remote, request)
                console("$name ACCEPT ${request.method} ${request.path.withoutQuery()} from $remote")
                CloudReplies.legacyReportAccepted(nowUtc)
            }
            answerTime && TIME_PATH.containsMatchIn(request.path) -> {
                val deviceTime = if (timeLocal) nowUtc.withZoneSameInstant(zone) else nowUtc
                val body = CloudReplies.timeBody(deviceTime)
                log.record("time", remote, request, mapOf("answer" to body))
                console("$name TIME   ${request.path.withoutQuery()} from $remote -> $body")
                CloudReplies.time(body, nowUtc)
            }
            else -> {
                log.record("unknown", remote, request)
                console("$name 404    ${request.method} ${request.header("host")}${request.path.withoutQuery()} from $remote")
                CloudReplies.notFound(nowUtc)
            }
        }
    }

    private fun backupFor(request: HttpRequest): String? = BackupStore.deviceOf(request.path)?.let { backups?.load(it) }

    /** The vendor app uploading the battery's configuration; kept so the battery can fetch it. */
    private fun storeBackup(request: HttpRequest, remote: String, nowUtc: ZonedDateTime): ByteArray {
        val upload = BackupStore.parseUpload(request.body)
        log.record("backup-stored", remote, request, mapOf("stored" to (upload != null).toString()))
        if (upload == null) {
            console("$name 404    POST ${request.path.withoutQuery()} from $remote (not a backup upload)")
            return CloudReplies.notFound(nowUtc)
        }
        backups!!.save(upload.first, upload.second)
        console("$name BACKUP stored for ${upload.first} from $remote (${upload.second.length} chars)")
        return CloudReplies.apiSuccess(nowUtc)
    }

    /**
     * A stored genuine reply if there is one; otherwise, if capturing this endpoint is enabled,
     * fetch it once from the real cloud. Falls back to the generic success reply.
     */
    private fun replayOrCapture(endpoint: Capturable, request: HttpRequest, remote: String, nowUtc: ZonedDateTime): ByteArray {
        val store = captures!!
        store.load(endpoint)?.let { stored ->
            log.record("replay", remote, request, mapOf("endpoint" to endpoint.key))
            console("$name REPLAY ${request.path.withoutQuery()} from $remote")
            return CaptureStore.replay(stored, nowUtc)
        }
        if (endpoint in capture && upstream != null) {
            val genuine = upstream.fetch(request)
            val status = genuine?.let(UpstreamFetcher::status)
            // Only a success is worth keeping: the vendor endpoint is often rate-limited (429), and
            // replaying that forever would leave the battery retrying. The battery's next retry
            // passes through again.
            if (genuine != null && status in 200..299) {
                store.save(endpoint, genuine)
                log.record("captured", remote, request, mapOf("endpoint" to endpoint.key, "bytes" to genuine.size.toString()))
                console("$name CAPTURED ${request.path.withoutQuery()} (${genuine.size} B) from the vendor cloud; replayed locally from now on")
                return genuine
            }
            console("$name capture of ${endpoint.key} failed (${status ?: "no reply"}); answering locally")
        }
        log.record("api", remote, request)
        console("$name ACCEPT ${request.method} ${request.path.withoutQuery()} from $remote")
        return CloudReplies.apiSuccess(nowUtc)
    }

    private companion object {
        val UPLOAD_PATH = Regex("^/data-upload/v1/venus/")
        val TIME_PATH = Regex("/getDateInfo")

        /** Plain-HTTP telemetry reports: Venus E 3.0 / D / A up to firmware 149, Venus E gen 1/2 always. */
        val LEGACY_REPORT = Regex("^/(prod/api/v1/setVenusDReporting|ems/api/v2/setAcCoupleReporting)")

        /** Console lines never show query strings or emails in the path: they identify the account. */
        fun String.withoutQuery() = TelemetryLog.redact(substringBefore('?'))
        const val CLOSE_AFTER_SECONDS = 25L
        const val IDLE_TIMEOUT_MILLIS = 120_000
        private const val MAX_LOGGED_BODY = 4_096
    }
}
