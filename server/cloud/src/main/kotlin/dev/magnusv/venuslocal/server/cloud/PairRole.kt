package dev.magnusv.venuslocal.server.cloud

/**
 * Which of two servers looks after the batteries. The batteries decide it: they are connected to one
 * server's broker, and the server they answered last is the active one. Nothing is elected.
 *
 * The other server stays quiet, but only while this one hears the batteries. When neither does, both
 * ask on their own broker: only the broker a battery is connected to passes the request on, and a
 * battery that is never asked restarts itself. That also covers a server that restarted while the
 * battery stayed on its broker, since the battery doesn't announce itself again then.
 *
 * Each server tells the other how long ago it was answered, never a clock time. Without a second
 * server ([paired] false) this one is always active.
 */
class PairRole(
    val paired: Boolean = false,
    /** An answer counts as fresh for this long; the same as the gateway's "online". */
    private val freshMillis: Long = 180_000,
    /** Without contact for this long the other server counts as gone. */
    private val lostMillis: Long = 35_000,
    /** Milliseconds that only go forward, whatever the wall clock does. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val startedAt = clock()
    private var mineAt: Long? = null
    private var theirsAt: Long? = null
    private var contactAt: Long? = null
    private var winsTie = false

    /** A battery answered this server. */
    @Synchronized
    fun answered() {
        mineAt = clock()
    }

    /** The other server was reached: how long ago a battery answered it (null: not since it started), and who acts when both know as little. */
    @Synchronized
    fun peerSays(answeredMillisAgo: Long?, winsTie: Boolean) {
        val now = clock()
        contactAt = now
        theirsAt = answeredMillisAgo?.let { now - it }
        this.winsTie = winsTie
    }

    /** For the other server's [peerSays]. */
    @get:Synchronized
    val answeredMillisAgo: Long? get() = mineAt?.let { clock() - it }

    /** The other server was reached lately. */
    @get:Synchronized
    val peerReachable: Boolean get() = contactAt?.let { clock() - it < lostMillis } == true

    /** This server raises the batteries' alerts, reads their BMS and runs the integrations that control them. */
    @get:Synchronized
    val active: Boolean get() {
        if (!paired) return true
        val now = clock()
        val mine = mineAt
        val theirs = theirsAt
        val reachable = contactAt?.let { now - it < lostMillis } == true
        return when {
            mine != null && now - mine < freshMillis && (theirs == null || mine >= theirs) -> true
            theirs != null && now - theirs < freshMillis && reachable -> false
            // Someone has to say that a battery is offline: the only one left, else the one it answered last.
            !reachable -> contactAt != null || now - startedAt >= lostMillis
            mine != null || theirs != null -> (mine ?: Long.MIN_VALUE) > (theirs ?: Long.MIN_VALUE)
            else -> winsTie
        }
    }

    /** The batteries are on the other server right now: nothing is asked here, and changes are refused. */
    @get:Synchronized
    val onPeer: Boolean get() {
        if (!paired || active) return false
        val now = clock()
        return theirsAt?.let { now - it < freshMillis } == true
    }

    /** The batteries answered here last, so silence here means something (it doesn't where they never were, or left). */
    @get:Synchronized
    val lastHere: Boolean get() = !paired || mineAt?.let { mine -> theirsAt?.let { mine >= it } ?: true } == true
}
