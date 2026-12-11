package dev.magnusv.venuslocal.transport.udp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UdpSweepTest {
    @Test
    fun `slash 24 yields 253 peers plus broadcast`() {
        val hosts = UdpSweep.hostsOf("192.168.0.101", 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.0.1", hosts.first())
        assertEquals("192.168.0.255", hosts.last())
        assertFalse("own address excluded", "192.168.0.101" in hosts)
    }

    @Test
    fun `large networks are narrowed to own slash 24`() {
        val hosts = UdpSweep.hostsOf("10.0.5.20", 16)
        assertEquals("10.0.5.1", hosts.first())
        assertEquals("10.0.5.255", hosts.last())
    }
}
