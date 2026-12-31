package dev.magnusv.venuslocal.server.hub.alerts

import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.server.hub.HubConfig
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Severity
import java.time.Duration
import java.time.Instant

/**
 * Turns readings into alerts. Pure and per device: feed it every reading and a periodic tick; it
 * remembers what it already reported so each condition fires once and clears once.
 *
 * Grid outages: the grid is lost when the battery starts running the backup socket off-grid
 * (activity `Backup`) and back once it does something that needs the grid (charging, passing through,
 * feeding the house) for [GRID_BACK_AFTER]; standing still or sleeping at the reserve keeps the outage
 * open. The same rules draw the outages from history (`hub/history/Outages.kt`).
 */
class AlertRules(private val settings: HubConfig.AlertSettings) {
    /** [low] / [offline] / [grid]: the alert that opened the condition, while it lasts. */
    private class State(
        var low: Alert? = null,
        var offline: Alert? = null,
        var lastReading: Instant? = null,
        var grid: Alert? = null,
        /** The first reading that needed the grid while an outage was open: the grid's return, if it lasts. */
        var gridBackAt: Instant? = null,
    )

    private val states = mutableMapOf<String, State>()

    /** Conditions that are open right now, oldest first: what's wrong at the moment, per battery. */
    @Synchronized
    fun active(): List<Alert> = states.values.flatMap { listOfNotNull(it.offline, it.low, it.grid) }.sortedBy { it.at }

    /** A removed battery: nothing about it is open any more. */
    @Synchronized
    fun forget(deviceId: String) {
        states.remove(deviceId)
    }

    /**
     * What was stored before a restart: an outage reported as lost but not yet back is still open,
     * so it's neither reported again nor lost.
     */
    @Synchronized
    fun seedGrid(deviceId: String, name: String, lostAt: Instant) {
        states.getOrPut(deviceId) { State() }.grid = gridLost(deviceId, name, lostAt)
    }

    /**
     * Taking over from the other server: what it reported and didn't close ([open], from the stored
     * events) is still open here, and silence counts from now.
     */
    @Synchronized
    fun takeOver(deviceId: String, open: List<Alert>, now: Instant) {
        states[deviceId] = State(
            low = open.firstOrNull { it.kind == AlertKind.LowBattery },
            offline = open.firstOrNull { it.kind == AlertKind.Offline },
            grid = open.firstOrNull { it.kind == AlertKind.GridLost },
            lastReading = now,
        )
    }

    /** A successful reading of [soc] percent at [at], while the battery was doing [activity]. */
    @Synchronized
    fun onReading(deviceId: String, name: String, soc: Int, at: Instant, activity: BatteryActivity? = null): List<Alert> {
        val state = states.getOrPut(deviceId) { State() }
        val alerts = mutableListOf<Alert>()
        if (state.offline != null) {
            state.offline = null
            alerts += Alert(deviceId, name, AlertKind.BackOnline, Severity.Info, "$name is back online", "Readings arrive again.", at, mapOf("name" to name))
        }
        state.lastReading = at
        val threshold = settings.lowBatteryPercent
        if (threshold > 0) {
            if (state.low == null && soc <= threshold) {
                val low = Alert(deviceId, name, AlertKind.LowBattery, Severity.Warning, "$name is low", "Charge is at $soc%.", at, mapOf("name" to name, "soc" to "$soc"))
                state.low = low
                alerts += low
            } else if (state.low != null && soc >= threshold + HYSTERESIS) {
                state.low = null
                alerts += Alert(deviceId, name, AlertKind.BatteryRecovered, Severity.Info, "$name recovered", "Charge is back at $soc%.", at, mapOf("name" to name, "soc" to "$soc"))
            }
        }
        when {
            activity == BatteryActivity.Backup -> {
                state.gridBackAt = null
                if (state.grid == null) gridLost(deviceId, name, at).also { state.grid = it; alerts += it }
            }
            activity in NEEDS_GRID && state.grid != null && state.gridBackAt == null -> state.gridBackAt = at
        }
        return alerts
    }

    /** Checks for silence and for a grid that has stayed back; call regularly, e.g. once a minute. */
    @Synchronized
    fun onTick(deviceId: String, name: String, now: Instant): List<Alert> {
        val state = states.getOrPut(deviceId) { State(lastReading = now) }
        val alerts = mutableListOf<Alert>()
        val back = state.gridBackAt
        if (state.grid != null && back != null && Duration.between(back, now) >= GRID_BACK_AFTER) {
            state.grid = null
            state.gridBackAt = null
            alerts += Alert(deviceId, name, AlertKind.GridBack, Severity.Info, "$name: grid power is back", "The battery uses the grid again.", back, mapOf("name" to name))
        }
        val last = state.lastReading ?: now.also { state.lastReading = it }
        val silent = Duration.between(last, now)
        if (state.offline == null && silent >= Duration.ofMinutes(settings.offlineMinutes)) {
            val offline = Alert(
                deviceId, name, AlertKind.Offline, Severity.Warning, "$name is offline", "No answer for ${silent.toMinutes()} minutes.", now,
                mapOf("name" to name, "minutes" to "${silent.toMinutes()}"),
            )
            state.offline = offline
            alerts += offline
        }
        return alerts
    }

    private fun gridLost(deviceId: String, name: String, at: Instant) =
        Alert(deviceId, name, AlertKind.GridLost, Severity.Info, "$name: grid power lost", "The battery runs the backup socket.", at, mapOf("name" to name))

    companion object {
        /** Points above the threshold before "recovered"; stops flapping around the line. */
        private const val HYSTERESIS = 5

        /** How long the battery must need the grid before it counts as back (a flicker isn't two outages). */
        val GRID_BACK_AFTER: Duration = Duration.ofMinutes(2)

        /** What the battery only does with the grid present. */
        val NEEDS_GRID = setOf(BatteryActivity.Charging, BatteryActivity.Bypass, BatteryActivity.Discharging)
    }
}
