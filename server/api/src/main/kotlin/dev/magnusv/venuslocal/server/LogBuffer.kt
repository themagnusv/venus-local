package dev.magnusv.venuslocal.server

import dev.magnusv.venuslocal.core.hubapi.LogLineDto
import dev.magnusv.venuslocal.core.hubapi.LogPageDto
import java.time.Instant

/**
 * The last [capacity] console lines, so the phone can follow the server's log live
 * (`GET /api/v1/log`) without access to the container. Each line gets the next sequence number;
 * a client asks for what came after the last one it has.
 */
class LogBuffer(private val capacity: Int = 3000, private val clock: () -> Instant = Instant::now) {
    private val lines = ArrayDeque<LogLineDto>()
    private var seq = 0L

    fun add(text: String) = synchronized(this) {
        lines.addLast(LogLineDto(++seq, clock().toString(), sourceOf(text), text))
        if (lines.size > capacity) lines.removeFirst()
    }

    /**
     * Lines with a sequence number above [after], oldest first, at most [limit]; [after] 0 gives the
     * newest [limit]. An [after] beyond the last line (the server restarted since) is treated as 0.
     */
    fun page(after: Long, limit: Int): LogPageDto = synchronized(this) {
        val n = limit.coerceIn(1, MAX_LIMIT)
        val page = if (after <= 0 || after > seq) lines.takeLast(n) else lines.filter { it.seq > after }.take(n)
        LogPageDto(page, page.lastOrNull()?.seq ?: after)
    }

    companion object {
        const val MAX_LIMIT = 1000

        /** From the prefix every part of the server prints: `mqtt   …`, `http …`/`https …`, `hub: …`. */
        fun sourceOf(text: String): String = when {
            text.startsWith("mqtt") -> "mqtt"
            text.startsWith("http") -> "http"
            text.startsWith("hub:") -> "hub"
            else -> "other"
        }
    }
}
