package dev.magnusv.venuslocal.server.hub.status

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The server's own life, to tell "the battery was gone" from "the server was": a heartbeat every
 * [HEARTBEAT] in `server-life.json`, a mark when it stops cleanly, and at each start an entry in
 * `server-outages.jsonl` for the time it was down: a clean stop (restart, update) or not (power loss,
 * crash, kill).
 */
class ServerLife(private val dir: Path, private val clock: () -> Instant = Instant::now) {
    data class Outage(val from: Instant, val to: Instant, val clean: Boolean) {
        val length: Duration get() = Duration.between(from, to)
    }

    private val state = dir.resolve("server-life.json")
    private val outagesFile = dir.resolve("server-outages.jsonl")

    lateinit var startedAt: Instant
        private set

    /** When the record began: the first start with this data folder. */
    lateinit var recordedSince: Instant
        private set

    private val heartbeat = Executors.newSingleThreadScheduledExecutor { Thread(it, "server-life").apply { isDaemon = true } }

    /** Records the downtime since the last run, then keeps the heartbeat going until a clean stop. */
    fun start() {
        Files.createDirectories(dir)
        startedAt = clock()
        val previous = runCatching { Json.parseToJsonElement(Files.readString(state)).jsonObject }.getOrNull()
        recordedSince = previous?.get("recordedSince")?.jsonPrimitive?.content?.let(Instant::parse) ?: startedAt
        if (previous != null) {
            val stopped = previous["stoppedAt"]?.jsonPrimitive?.content?.let(Instant::parse)
            val lastAlive = stopped ?: previous["heartbeatAt"]?.jsonPrimitive?.content?.let(Instant::parse)
            if (lastAlive != null && lastAlive.isBefore(startedAt)) {
                val line = buildJsonObject {
                    put("from", lastAlive.toString())
                    put("to", startedAt.toString())
                    put("clean", stopped != null)
                }
                Files.writeString(outagesFile, "$line\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND)
            }
        }
        write(stoppedAt = null)
        heartbeat.scheduleWithFixedDelay({ runCatching { write(stoppedAt = null) } }, HEARTBEAT.seconds, HEARTBEAT.seconds, TimeUnit.SECONDS)
        Runtime.getRuntime().addShutdownHook(Thread { runCatching { stop() } })
    }

    /** A clean stop: the next start counts the downtime as a restart, not a crash. */
    fun stop() {
        heartbeat.shutdownNow()
        write(stoppedAt = clock())
    }

    /** Newest first. */
    fun outages(): List<Outage> = runCatching { Files.readAllLines(outagesFile) }.getOrDefault(emptyList())
        .mapNotNull { line ->
            runCatching {
                val o = Json.parseToJsonElement(line).jsonObject
                Outage(Instant.parse(o["from"]!!.jsonPrimitive.content), Instant.parse(o["to"]!!.jsonPrimitive.content), o["clean"]!!.jsonPrimitive.content.toBoolean())
            }.getOrNull()
        }
        .sortedByDescending { it.from }

    /** Share of [window] (back from now, but not before the record began) the server was running. */
    fun availability(window: Duration): Double {
        val now = clock()
        val from = maxOf(now.minus(window), recordedSince)
        val span = Duration.between(from, now).toMillis().takeIf { it > 0 } ?: return 1.0
        val down = outages().sumOf { o ->
            val start = maxOf(o.from, from)
            val end = minOf(o.to, now)
            if (end.isAfter(start)) Duration.between(start, end).toMillis() else 0L
        }
        return 1.0 - down.toDouble() / span
    }

    @Synchronized
    private fun write(stoppedAt: Instant?) {
        val json = buildJsonObject {
            put("recordedSince", recordedSince.toString())
            put("startedAt", startedAt.toString())
            put("heartbeatAt", clock().toString())
            stoppedAt?.let { put("stoppedAt", it.toString()) }
        }
        val tmp = dir.resolve("server-life.json.tmp")
        Files.writeString(tmp, json.toString())
        Files.move(tmp, state, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private companion object {
        val HEARTBEAT: Duration = Duration.ofSeconds(30)
    }
}
