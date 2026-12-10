package dev.magnusv.venuslocal.transport.udp

/**
 * Every datagram this process exchanges with batteries, for whoever wants a record of it (the
 * home server writes it into its rolling debug log). Null = nobody listens; the app leaves it so.
 */
object UdpTraffic {
    /** What happened, e.g. `send`, `reply`, `timeout`, `sweep`, `sweep-reply`. */
    data class Event(val kind: String, val host: String, val port: Int, val fields: Map<String, String>)

    @Volatile
    var tap: ((Event) -> Unit)? = null

    internal fun emit(kind: String, host: String, port: Int, vararg fields: Pair<String, Any?>) {
        val listener = tap ?: return
        runCatching { listener(Event(kind, host, port, fields.filter { it.second != null }.associate { it.first to it.second.toString() })) }
    }
}
