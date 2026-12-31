package dev.magnusv.venuslocal.feature.stats

import dev.magnusv.venuslocal.core.hubapi.PeerDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPairTest {
    private fun peer(url: String, batteriesHere: Boolean, reachable: Boolean = true, catchingUp: Boolean = false) =
        PeerDto(url, batteriesHere = batteriesHere, reachable = reachable, catchingUp = catchingUp, lastContact = "2026-12-30T20:00:00Z")

    @Test
    fun serversKeepTheirPlacesWhicheverAnswers() {
        val before = ServerPair.of("http://192.168.0.10:8080", null, peer("http://192.168.0.11:8080", batteriesHere = true))
        val after = ServerPair.of("http://192.168.0.11:8080", null, peer("http://192.168.0.10:8080", batteriesHere = true))
        assertEquals(listOf("192.168.0.10", "192.168.0.11"), listOf(before.left.host, before.right.host))
        assertEquals(listOf("192.168.0.10", "192.168.0.11"), listOf(after.left.host, after.right.host))
        assertTrue(before.left.hasBattery && !before.right.hasBattery)
        assertTrue(after.right.hasBattery && !after.left.hasBattery)
    }

    @Test
    fun aSilentServerHasNoLinkAndNoBattery() {
        val pair = ServerPair.of("192.168.0.10:8080", null, peer("http://192.168.0.11:8080", batteriesHere = false, reachable = false, catchingUp = true))
        assertEquals(ServerPair.Link.None, pair.link)
        assertFalse(pair.right.answers)
        assertFalse(pair.right.hasBattery)
    }

    @Test
    fun fetchingHistoryIsNotInSync() =
        assertEquals(ServerPair.Link.CatchingUp, ServerPair.of("a:1", null, peer("http://b:1", batteriesHere = true, catchingUp = true)).link)

    @Test
    fun theSharedAddressIsNeitherServersOwn() {
        val peer = peer("http://192.168.0.11:8080", batteriesHere = true)
        val pair = ServerPair.of("192.168.0.12:8080", "http://192.168.0.10:8080", peer)
        assertEquals("192.168.0.12", pair.shared)
        assertEquals(listOf("192.168.0.10", "192.168.0.11"), listOf(pair.left.host, pair.right.host))
        assertEquals(null, ServerPair.of("192.168.0.10:8080", "http://192.168.0.10:8080", peer).shared)
        // The answering server's own address isn't known: nothing is claimed about the configured one.
        assertEquals(null, ServerPair.of("192.168.0.12:8080", null, peer).shared)
    }

    @Test
    fun portsShowWhereHostsAreTheSame() {
        val pair = ServerPair.of("10.0.0.1:1", "http://10.0.0.1:2", peer("http://10.0.0.1:3", batteriesHere = true))
        assertEquals(listOf("10.0.0.1:2", "10.0.0.1:3", "10.0.0.1:1"), listOf(pair.left.host, pair.right.host, pair.shared))
    }
}
