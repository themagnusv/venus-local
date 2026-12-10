package dev.magnusv.venuslocal.server.hub.alerts

import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Severity
import java.time.Instant

/**
 * The battery's protection flags (`ei`, `eb` in its MQTT status) as events: every change is kept. A
 * value outside normal running is a protection trip, and the return to normal its end. Pure and per
 * battery, like [AlertRules].
 *
 * Seen on Control 148: `ei` 0 on grid, 80 running the backup socket off-grid, 1200000080 for the
 * minute its output was cut off-grid when a load started. The digits before the last eight read as
 * an inverter fault number; 12 came with an overload, so it is named that. `eb` has only been seen
 * at 0.
 */
class ProtectionFlags {
    /** Per battery and flag: the last value seen. */
    private val last = mutableMapOf<String, MutableMap<String, String>>()

    /** What was stored before a restart, so the first reading isn't taken for a change. */
    @Synchronized
    fun seed(deviceId: String, flag: String, value: String) {
        last.getOrPut(deviceId) { mutableMapOf() }[flag] = value
    }

    @Synchronized
    fun forget(deviceId: String) {
        last.remove(deviceId)
    }

    /** The flags of one reading; what changed since the last, as events. */
    @Synchronized
    fun onFlags(deviceId: String, name: String, flags: Map<String, String>, at: Instant): List<Alert> {
        val seen = last.getOrPut(deviceId) { mutableMapOf() }
        return flags.mapNotNull { (flag, value) ->
            val was = seen.put(flag, value)
            when {
                was == value -> null
                // The first value after a start with nothing stored: only a trip is worth an event.
                was == null -> if (normal(flag, value)) null else trip(deviceId, name, flag, value, null, at)
                !normal(flag, value) -> trip(deviceId, name, flag, value, was, at)
                !normal(flag, was) -> Alert(
                    deviceId, name, AlertKind.ProtectionCleared, Severity.Info, "$name: protection trip over",
                    "$flag $value (was $was).", at, params(name, flag, value, was),
                )
                else -> Alert(
                    deviceId, name, AlertKind.ProtectionFlags, Severity.Info, "$name: protection flags changed",
                    "$flag $value (was $was).", at, params(name, flag, value, was),
                )
            }
        }
    }

    private fun trip(deviceId: String, name: String, flag: String, value: String, was: String?, at: Instant): Alert {
        val fault = fault(value)
        val meaning = FAULTS[fault]?.let { ", probably $it" } ?: ""
        return Alert(
            deviceId, name, AlertKind.ProtectionTrip, Severity.Warning, "$name: protection trip",
            "$flag $value${was?.let { " (was $it)" } ?: ""}$meaning.", at,
            params(name, flag, value, was) + listOfNotNull(fault?.let { "fault" to it }),
        )
    }

    private fun params(name: String, flag: String, value: String, was: String?) =
        mapOf("name" to name, "flag" to flag, "code" to value) + listOfNotNull(was?.let { "was" to it })

    companion object {
        /** The values seen in normal running: `ei` 0 on grid and 80 off-grid, `eb` 0. */
        private val NORMAL = mapOf("ei" to setOf("0", "80"), "eb" to setOf("0"))

        /** Inverter fault numbers named so far (12 came with a load starting off-grid). */
        private val FAULTS = mapOf("12" to "overload")

        fun normal(flag: String, value: String) = value in (NORMAL[flag] ?: setOf("0"))

        /** The digits before the last eight of a long value: the inverter fault number. */
        fun fault(value: String): String? = value.takeIf { it.length > 8 && it.all(Char::isDigit) }?.dropLast(8)?.trimStart('0')?.ifEmpty { null }
    }
}
