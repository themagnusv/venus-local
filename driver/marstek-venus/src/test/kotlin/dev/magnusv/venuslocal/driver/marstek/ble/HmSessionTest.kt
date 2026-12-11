package dev.magnusv.venuslocal.driver.marstek.ble

import dev.magnusv.venuslocal.core.device.link.BleLink
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import dev.magnusv.venuslocal.driver.marstek.hm.HmFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HmSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Echoes every command after [replyDelay] ms, except the ones in [silent]. */
    private inner class EchoLink(private val replyDelay: Long, private val silent: Set<Int> = emptySet()) : BleLink {
        val sent = mutableListOf<Pair<Int, Long>>()
        val replied = mutableListOf<Pair<Int, Long>>()
        private val notifications = Channel<ByteArray>(Channel.UNLIMITED)
        override val connected = MutableStateFlow(true)
        override val incoming = notifications.receiveAsFlow()

        override suspend fun write(bytes: ByteArray, withResponse: Boolean) {
            val command = bytes[3].toInt() and 0xFF
            synchronized(sent) { sent += command to System.currentTimeMillis() }
            if (command in silent) return
            scope.launch {
                delay(replyDelay)
                synchronized(replied) { replied += command to System.currentTimeMillis() }
                notifications.send(HmFrame(command, byteArrayOf(0x01)).encode())
            }
        }

        override fun close() = Unit
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun commandsNeverOverlap() = runBlocking {
        val link = EchoLink(replyDelay = 100)
        val session = HmSession(link, VenusModel.VenusE3, scope).also { it.start() }

        val acks = listOf(0x59, 0x0F, 0x19).map { cmd -> async { session.send(cmd, byteArrayOf(0x01)) } }.awaitAll()

        assertEquals(listOf(true, true, true), acks)
        val sent = link.sent.filter { it.first != 0x03 }
        assertEquals(3, sent.size)
        sent.zipWithNext().forEach { (first, next) ->
            val reply = link.replied.first { it.first == first.first }.second
            assertTrue("0x%02x went out before 0x%02x was answered".format(next.first, first.first), next.second >= reply + 250)
        }
        session.close()
    }

    @Test
    fun writesAreSentOnceEvenWithoutAcknowledgement() = runBlocking {
        val link = EchoLink(replyDelay = 50, silent = setOf(0x15))
        val session = HmSession(link, VenusModel.VenusE3, scope).also { it.start() }

        assertFalse(session.send(0x15, byteArrayOf(0x58, 0x02)))
        assertEquals(1, link.sent.count { it.first == 0x15 })
        session.close()
    }
}
