package dev.magnusv.venuslocal.server.hub.history

import dev.magnusv.venuslocal.server.hub.db.ActivityRow
import java.time.Duration
import java.time.Instant

/** A grid outage. [to] null: still going on. [toKnown] false: the data stops at [to]; when the grid came back is unknown. */
data class Outage(val from: Instant, val to: Instant?, val toKnown: Boolean)

/**
 * Grid outages from what the battery did, the same rules as the live alerts (AlertRules): an outage
 * starts with the first `Backup` reading (the battery runs the backup socket off-grid), stays open
 * while it stands still, sleeps or updates (at the reserve it stops supplying, the grid is still
 * gone), and ends with the first reading that needs the grid (charging, passing through, feeding the
 * house). Outages less than [join] apart are one. A gap in the data ends an outage at its last
 * reading with an unknown end. One is still going on only when the newest reading belongs to it and
 * is recent ([fresh] before [now]).
 */
object Outages {
    private val NEEDS_GRID = setOf("Charging", "Bypass", "Discharging")

    fun from(
        rows: List<ActivityRow>,
        now: Instant,
        join: Duration = Duration.ofMinutes(2),
        fresh: Duration = Duration.ofMinutes(5),
    ): List<Outage> {
        val found = mutableListOf<Outage>()
        var start: Instant? = null
        var last: Instant? = null
        for (row in rows) {
            val open = start
            if (open != null && row.gapBefore) {
                found += Outage(open, last, toKnown = false)
                start = null
            }
            when {
                row.activity == "Backup" -> if (start == null) start = row.ts
                row.activity in NEEDS_GRID && start != null -> {
                    found += Outage(start, row.ts, toKnown = true)
                    start = null
                }
            }
            last = row.ts
        }
        val open = start
        if (open != null && last != null) {
            found += if (Duration.between(last, now) <= fresh) Outage(open, null, toKnown = true) else Outage(open, last, toKnown = false)
        }
        return joined(found, join)
    }

    private fun joined(outages: List<Outage>, join: Duration): List<Outage> = outages.fold(mutableListOf()) { out, next ->
        val previous = out.lastOrNull()
        val end = previous?.to
        if (previous != null && end != null && previous.toKnown && Duration.between(end, next.from) < join) {
            out[out.lastIndex] = previous.copy(to = next.to, toKnown = next.toKnown)
        } else {
            out += next
        }
        out
    }
}
