package dev.magnusv.venuslocal.server.hub.setup

import dev.magnusv.venuslocal.server.cloud.CloudActivity
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.db.DeviceRow
import dev.magnusv.venuslocal.server.hub.peer.PeerLink
import java.time.Duration
import java.time.Instant

/**
 * Whether the setup works, judged from what the batteries actually do: they reach this server (so
 * DNS points at it), get their time, have their uploads taken, stay on the local broker, and get
 * recorded. Each finding says what to fix. Shown by the installer, the app and the web UI.
 */
class SetupCheck(
    /** Null when the stand-in cloud is off (CLOUD=0). */
    private val activity: CloudActivity?,
    /** Null when the broker isn't set up. */
    private val gateway: MqttGateway?,
    private val devices: () -> List<DeviceRow>,
    private val role: PairRole = PairRole(),
    /** The second server; null without one. */
    private val peer: (() -> PeerLink.Status)? = null,
    /** The address that moves between two servers; null without one. */
    private val shared: SharedAddress? = null,
    private val clock: () -> Instant = Instant::now,
) {
    enum class State { Ok, Warn, Fail, Off }

    data class Finding(val id: String, val state: State, val title: String, val detail: String)

    fun run(): List<Finding> {
        val now = clock()
        fun ago(at: Instant) = Duration.between(at, now).let { if (it.toMinutes() < 1) "just now" else "${it.toMinutes()} min ago" }
        fun recent(at: Instant?, within: Duration) = at != null && Duration.between(at, now) <= within
        // On the other of two servers it calls that one: nothing is wrong here.
        val away = role.onPeer
        return buildList {
            peer?.invoke()?.let { add(peerFinding(it)) }
            shared?.let {
                add(
                    if (it.answers()) Finding("shared", State.Ok, "The shared address answers", "${it.address}: set it as the DNS server in your router, and in the app.")
                    else Finding("shared", State.Fail, "The shared address doesn't answer", "${it.address} is on neither server. On both, see: docker compose logs address"),
                )
            }
            if (away) {
                for ((id, title) in listOf("cloud" to "The battery's calls", "time" to "The battery's time", "uploads" to "The battery's uploads", "broker" to "Local MQTT broker")) {
                    add(Finding(id, State.Off, title, "The battery is on the other server."))
                }
            } else if (activity == null) {
                add(Finding("cloud", State.Off, "Stand-in cloud", "Off (CLOUD=0): batteries can't reach this server in place of the vendor cloud."))
            } else {
                val calls = listOf("time", "upload", "api", "backup-served").mapNotNull(activity::lastSeen).maxByOrNull { it.first }
                add(
                    if (recent(calls?.first, CALL_WINDOW)) Finding("cloud", State.Ok, "The battery reaches this server", "Last call ${ago(calls!!.first)} from ${calls.second}.")
                    else Finding(
                        "cloud", State.Fail, "The battery doesn't reach this server",
                        "Point marstekcloud.com and hamedata.com at this server's address, in your router's DNS or with the dns service, " +
                            "and make sure the battery uses that DNS." + (calls?.let { " Last call ${ago(it.first)}." } ?: ""),
                    ),
                )
                val time = activity.lastSeen("time")
                add(
                    if (recent(time?.first, CALL_WINDOW)) Finding("time", State.Ok, "The battery gets its time here", "Last asked ${ago(time!!.first)}.")
                    else Finding("time", State.Warn, "The battery hasn't asked for the time", "Its schedules run on its own clock until it does; it asks every few minutes once it reaches this server."),
                )
                val upload = listOf("upload", "api").mapNotNull(activity::lastSeen).maxByOrNull { it.first }
                add(
                    if (recent(upload?.first, UPLOAD_WINDOW)) Finding("uploads", State.Ok, "Uploads are taken", "Last one ${ago(upload!!.first)}.")
                    else Finding(
                        "uploads", State.Warn, "No uploads arriving",
                        "Without them the battery's buffer fills and its firmware resets the network chip or restarts. It uploads every few minutes once it reaches this server.",
                    ),
                )
            }
            if (away) Unit else if (gateway == null) {
                add(Finding("broker", State.Off, "Local MQTT broker", "Not set up (MQTT_BROKER). Without it Control 148 and 151 restart every few minutes when the vendor cloud is out of reach."))
            } else {
                val online = gateway.ids.mapNotNull(gateway::status).any { it.online }
                val rejected = activity?.tlsRejectedAt
                add(
                    when {
                        online -> Finding("broker", State.Ok, "The battery is on the local broker", "It answers its status requests.")
                        recent(rejected, CALL_WINDOW) -> Finding(
                            "broker", State.Fail, "The battery refused the broker's certificate",
                            "It does that over Ethernet. Connect the battery over Wi-Fi; over Wi-Fi it accepts this server's certificate.",
                        )
                        else -> Finding(
                            "broker", State.Fail, "The battery isn't on the local broker",
                            "Point its AWS IoT host (for EU batteries a40nr6osvmmaw-ats.iot.eu-west-3.amazonaws.com) at this server, like the cloud names, and keep the battery on Wi-Fi.",
                        )
                    },
                )
            }
            val recorded = runCatching(devices).getOrElse {
                add(Finding("history", State.Fail, "History store unavailable", "${it.message}"))
                return@buildList
            }
            val newest = recorded.mapNotNull { it.lastSeen }.maxOrNull()
            add(
                when {
                    recorded.isEmpty() -> Finding("history", State.Warn, "No battery recorded yet", "The hub records a battery once it's on the broker, or found on the network (LAN_SUBNET).")
                    recent(newest, RECORD_WINDOW) -> Finding("history", State.Ok, "Recording ${recorded.joinToString { it.name }}", "Last reading ${ago(newest!!)}.")
                    else -> Finding("history", State.Warn, "No recent readings", "The last one was ${newest?.let(::ago) ?: "never"}. Check the battery's power and its connection to the broker.")
                },
            )
        }
    }

    private fun peerFinding(peer: PeerLink.Status): Finding {
        val ahead = peer.clockAheadMillis ?: 0
        return when {
            !peer.reachable -> Finding("peer", State.Fail, "The other server isn't reached", "${peer.problem ?: "No answer"} (${peer.url}).")
            kotlin.math.abs(ahead) > CLOCK_OFF_MILLIS -> Finding(
                "peer", State.Warn, "The servers' clocks differ", "By ${kotlin.math.abs(ahead) / 1000} s. Both need the right time (NTP): the newer change wins by its time.",
            )
            peer.catchingUp -> Finding("peer", State.Warn, "The other server is reached", "Its history is still being fetched.")
            else -> Finding("peer", State.Ok, "The other server is reached", "Both have the same history and settings.")
        }
    }

    private companion object {
        const val CLOCK_OFF_MILLIS = 5_000
        /** The battery asks for the time every ~10 minutes. */
        val CALL_WINDOW: Duration = Duration.ofMinutes(30)
        val UPLOAD_WINDOW: Duration = Duration.ofMinutes(20)
        val RECORD_WINDOW: Duration = Duration.ofMinutes(5)
    }
}
