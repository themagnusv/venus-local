package dev.magnusv.venuslocal.core.device.driver

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/**
 * The app's own side of the live log: what its drivers log and every call to the home hub. Kept in
 * memory only (the last [CAPACITY] lines), so it costs nothing when nobody looks.
 */
object AppLog {
    data class Line(val seq: Long, val ts: Instant, val source: String, val text: String)

    private const val CAPACITY = 2_000
    private val lines = ArrayDeque<Line>(CAPACITY)
    private var seq = 0L

    private val _version = MutableStateFlow(0L)
    /** The newest line's sequence number; changes with every new line. */
    val version: StateFlow<Long> = _version.asStateFlow()

    fun add(source: String, text: String) {
        val next = synchronized(lines) {
            if (lines.size == CAPACITY) lines.removeFirst()
            lines.addLast(Line(++seq, Instant.now(), source, text))
            seq
        }
        _version.value = next
    }

    /** Lines after [after], oldest first. */
    fun since(after: Long): List<Line> = synchronized(lines) { lines.filter { it.seq > after } }
}
