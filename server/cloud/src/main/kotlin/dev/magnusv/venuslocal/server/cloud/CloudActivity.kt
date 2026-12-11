package dev.magnusv.venuslocal.server.cloud

import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * What each battery last did with the stand-in cloud, for the setup check and the server page: whether
 * it reaches this server at all, gets its time, has its uploads taken, how often, and whether the
 * broker refused one's TLS (the battery does that over Ethernet, where it rejects the self-signed
 * certificate). Callers are told apart by address; requests from this machine itself (the container's
 * health check) don't count.
 */
class CloudActivity {
    /** One address calling the stand-in cloud, usually one battery. */
    class Caller internal constructor(val address: String) {
        private val times = ConcurrentHashMap<String, ArrayDeque<Instant>>()

        /** From the battery's time request: its cloud id (`uid`), model code (`aid`) and Control firmware (`sv`). */
        @Volatile var cloudId: String? = null
            internal set
        @Volatile var modelCode: String? = null
            internal set
        @Volatile var firmware: Int? = null
            internal set

        internal fun note(kind: String, at: Instant) {
            val recent = times.computeIfAbsent(kind) { ArrayDeque() }
            synchronized(recent) {
                recent.addLast(at)
                while (recent.size > KEEP) recent.removeFirst()
            }
        }

        /** When this caller last made a [kind] call (`time`, `upload`, `api`, ...). */
        fun last(kind: String): Instant? = times[kind]?.let { synchronized(it) { it.lastOrNull() } }

        /** The usual spacing of [kind] calls (median of the recent ones); null with fewer than three. */
        fun every(kind: String): Duration? {
            val recent = times[kind]?.let { synchronized(it) { it.toList() } } ?: return null
            if (recent.size < 3) return null
            val gaps = recent.zipWithNext { a, b -> Duration.between(a, b) }.sorted()
            return gaps[gaps.size / 2]
        }

        /** The newest of any of [kinds]. */
        fun lastOf(vararg kinds: String): Instant? = kinds.mapNotNull(::last).maxOrNull()
    }

    private val callers = ConcurrentHashMap<String, Caller>()

    @Volatile var tlsRejectedAt: Instant? = null
        private set

    /** Every address that called, newest first. */
    fun callers(): List<Caller> = callers.values.sortedByDescending { it.lastOf(*KINDS.toTypedArray()) }

    fun note(kind: String, remote: String, path: String?, extra: Map<String, String>, at: Instant = Instant.now()) {
        if (kind == "mqtt-log" && extra["line"]?.contains("unknown ca", ignoreCase = true) == true) tlsRejectedAt = at
        if (kind !in KINDS || isLocal(remote)) return
        val caller = callers.computeIfAbsent(remote) { Caller(remote) }
        caller.note(kind, at)
        if (kind == "time" && path != null) {
            val query = path.substringAfter('?', "").split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            query["uid"]?.takeIf { it.isNotBlank() }?.let { caller.cloudId = it }
            query["aid"]?.takeIf { it.isNotBlank() }?.let { caller.modelCode = it }
            query["sv"]?.toIntOrNull()?.let { caller.firmware = it }
        }
    }

    /** The newest [kind] call from any battery. */
    fun lastSeen(kind: String): Pair<Instant, String>? =
        callers.values.mapNotNull { c -> c.last(kind)?.let { it to c.address } }.maxByOrNull { it.first }

    companion object {
        /** Calls a battery makes on its own. */
        val KINDS = setOf("time", "upload", "api", "backup-served")
        private const val KEEP = 12

        private fun isLocal(remote: String) = remote == "127.0.0.1" || remote == "::1" || remote == "0:0:0:0:0:0:0:1" || remote == "localhost"
    }
}
