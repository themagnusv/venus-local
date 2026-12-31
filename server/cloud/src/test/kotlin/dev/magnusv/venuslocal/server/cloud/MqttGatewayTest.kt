package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import kotlin.concurrent.thread

class MqttGatewayTest {
    private val id = "a1B2c3D4e5F6g7H8i9J0k1L2"
    private val request = "marstek_energy/VNSE3-0/App/$id/ctrl"
    private val answer = "marstek_energy/VNSE3-0/device/$id/ctrl"
    private val status = "cd=1,tot_i=877,wor_m=1,led=1"

    /** A battery that answers each request on another thread, like the broker would deliver it. */
    private fun gateway(reply: (String) -> String?): Pair<MqttGateway, MutableList<String>> {
        val sent = Collections.synchronizedList(mutableListOf<String>())
        lateinit var g: MqttGateway
        g = MqttGateway(
            publish = { _, payload ->
                sent += payload
                reply(payload)?.let { text -> thread { Thread.sleep(20); g.onMessage(answer, text) } }
            },
            console = {}, pollSeconds = 0, gapMillis = 50, answerMillis = 300,
        )
        g.onMessage(request, MqttGateway.POLL) // the battery announces itself
        return g to sent
    }

    @Test fun `topics`() {
        assertTrue(MqttGateway.isRequestTopic(request))
        assertTrue(MqttGateway.isRequestTopic("hame_energy/HMA-1/App/0123456789ab/ctrl"))
        assertFalse(MqttGateway.isRequestTopic(answer))
        assertFalse(MqttGateway.isRequestTopic("marstek_energy/App/ctrl"))
        assertTrue(MqttGateway.isAnswerTopic(answer))
        assertEquals(id, MqttGateway.idOf(answer))
    }

    @Test fun `answers are matched to their request`() {
        assertEquals(1, MqttGateway.commandOf("cd=01"))
        assertEquals(56, MqttGateway.commandOf("cd=56, ret = 1;    set dod = 80, now dod = 80"))
        assertTrue(MqttGateway.answers(56, "cd=56, ret = 1;    set dod = 80, now dod = 80"))
        assertTrue(MqttGateway.answers(1, status))
        assertFalse(MqttGateway.answers(59, status))
        assertTrue(MqttGateway.answers(10, "wifi_v=202512040647"))
        assertTrue(MqttGateway.answers(11, "ret=1"))
    }

    @Test fun `a write is answered and followed by a status read`() {
        val (g, sent) = gateway { p -> if (p == MqttGateway.POLL) status.replace("led=1", "led=0") else "cd=59,ret=0" }
        val reply = g.command(id, "cd=59,led=0")
        assertEquals("cd=59,ret=0", reply.answer)
        assertEquals(status.replace("led=1", "led=0"), reply.status?.payload)
        assertTrue(reply.status!!.online)
        assertEquals(listOf("cd=59,led=0", MqttGateway.POLL), sent)
        assertEquals(id, g.idFor("0a1b2c3de4f5", knownDevices = 1))
    }

    @Test fun `a read returns its answer only`() {
        val (g, sent) = gateway { "cd=26,dev_net_info:ip:192.168.0.101" }
        assertEquals("cd=26,dev_net_info:ip:192.168.0.101", g.command(id, "cd=26").answer)
        assertEquals(listOf("cd=26"), sent)
    }

    @Test fun `no answer is reported, never resent`() {
        val (g, sent) = gateway { null }
        val reply = g.command(id, "cd=56,dod=80")
        assertNull(reply.answer)
        assertNull(reply.status)
        assertEquals(listOf("cd=56,dod=80", MqttGateway.POLL), sent)
    }

    @Test fun `one request at a time, with a gap`() {
        val times = Collections.synchronizedList(mutableListOf<Long>())
        val (g, _) = gateway { p -> times += System.currentTimeMillis(); if (p == MqttGateway.POLL) status else "cd=2,md=1" }
        val workers = (1..3).map { thread { g.request(id, "cd=2,md=1") } }
        workers.forEach { it.join() }
        assertEquals(3, times.size)
        times.sorted().zipWithNext().forEach { (a, b) -> assertTrue("gap ${b - a} ms", b - a >= 50) }
    }

    @Test fun `dangerous and unknown commands are refused`() {
        val (g, _) = gateway { "x" }
        assertThrows(IllegalArgumentException::class.java) { g.command(id, "cd=5,rs=1") }
        assertThrows(IllegalArgumentException::class.java) { g.command(id, "cd=18,seq_check") }
        assertThrows(IllegalArgumentException::class.java) { g.command(id, "led=0") }
        assertThrows(IllegalArgumentException::class.java) { g.command("other", "cd=59,led=0") }
    }

    @Test fun `pairing needs a single battery or an explicit pair`() {
        val (g, _) = gateway { null }
        assertNull(g.idFor("0a1b2c3de4f5", knownDevices = 2))
        val paired = MqttGateway({ _, _ -> }, {}, pollSeconds = 0, pairs = mapOf("0a1b2c3de4f5" to id))
        paired.onMessage(request, MqttGateway.POLL)
        assertEquals(id, paired.idFor("0A1B2C3DE4F5", knownDevices = 2))
        assertNull(paired.idFor("aabbccddeeff", knownDevices = 2))
    }

    @Test fun `while the battery is on the other server nothing is asked, but one that announces itself is`() {
        val sent = Collections.synchronizedList(mutableListOf<String>())
        val role = PairRole(paired = true)
        lateinit var g: MqttGateway
        g = MqttGateway(
            publish = { _, payload -> sent += payload; thread { g.onMessage(answer, status) } },
            console = {}, pollSeconds = 1, gapMillis = 10, answerMillis = 300, role = role,
        )
        role.peerSays(answeredMillisAgo = 1_000, winsTie = false)
        g.learn(listOf(request, "nonsense"))
        assertEquals(setOf(id), g.ids)
        g.start()
        Thread.sleep(2_500)
        assertEquals(emptyList<String>(), sent)
        g.onMessage(request, MqttGateway.POLL)
        Thread.sleep(1_500)
        assertTrue(sent.isNotEmpty() && role.active)
    }
}
