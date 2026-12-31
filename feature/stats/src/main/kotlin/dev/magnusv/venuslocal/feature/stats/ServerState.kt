package dev.magnusv.venuslocal.feature.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.magnusv.venuslocal.core.hubapi.HubClient
import dev.magnusv.venuslocal.core.hubapi.HubException
import dev.magnusv.venuslocal.core.hubapi.HubSettings
import dev.magnusv.venuslocal.core.hubapi.PeerDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.Instant

internal enum class Answer { Yes, No, WrongPassword }

/** The configured server as last heard, and its pair when there are two. */
internal data class ServerState(val answer: Answer, val pair: ServerPair? = null)

/**
 * Two servers for the same batteries. They keep their places by address, so after a takeover only the
 * battery's line moves.
 */
internal data class ServerPair(
    val left: Node,
    val right: Node,
    val link: Link,
    /** The address that moves between them; null when the app uses one server's own address, or can't tell. */
    val shared: String? = null,
) {
    data class Node(val host: String, val hasBattery: Boolean, val answers: Boolean, val lastContact: Instant? = null)

    enum class Link { InSync, CatchingUp, None }

    companion object {
        /** [configured]: the address the app uses. [own]: the one of the server that answered there, as the other one knows it. */
        fun of(configured: String, own: String?, peer: PeerDto): ServerPair {
            val answering = bare(own ?: configured)
            val other = bare(peer.url)
            val shared = bare(configured).takeIf { own != null && it != answering && it != other }
            // Ports only where the hosts alone wouldn't tell the addresses apart.
            val hosts = listOfNotNull(answering, other, shared).map { it.substringBeforeLast(':') }
            fun shown(address: String) = if (hosts.distinct().size == hosts.size) address.substringBeforeLast(':') else address
            val (left, right) = listOf(
                Node(shown(answering), hasBattery = peer.batteriesHere, answers = true),
                Node(
                    shown(other), hasBattery = !peer.batteriesHere && peer.reachable, answers = peer.reachable,
                    lastContact = peer.lastContact?.let { runCatching { Instant.parse(it) }.getOrNull() },
                ),
            ).sortedBy { it.host }
            val link = if (!peer.reachable) Link.None else if (peer.catchingUp) Link.CatchingUp else Link.InSync
            return ServerPair(left, right, link, shared?.let(::shown))
        }

        private fun bare(address: String): String = address.substringAfter("://").substringBefore('/')
    }
}

/** Asks the server every few seconds while the screen is open; null before the first answer. */
@Composable
internal fun rememberServerState(settings: HubSettings?): State<ServerState?> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<ServerState?>(null, settings, lifecycle) {
        value = null
        if (settings == null) return@produceState
        val client = HubClient(settings.address, settings.token)
        /** Each server's own address, by the address of the other one, which is the one that knows it. Asked once: null, not reachable from this phone. */
        val own = mutableMapOf<String, String?>()
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = try {
                    val peer = client.server().peer
                    if (peer != null && peer.reachable && peer.url !in own) {
                        own[peer.url] = try {
                            HubClient(peer.url, settings.token).server().peer?.url
                        } catch (_: HubException) {
                            null
                        }
                    }
                    ServerState(Answer.Yes, peer?.let { ServerPair.of(settings.address, own[it.url], it) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    when ((e as? HubException)?.status) {
                        null -> ServerState(Answer.No)
                        401, 403 -> ServerState(Answer.WrongPassword)
                        // An older server without this call.
                        else -> ServerState(Answer.Yes)
                    }
                }
                delay(REFRESH_MILLIS)
            }
        }
    }
}

private const val REFRESH_MILLIS = 5_000L
