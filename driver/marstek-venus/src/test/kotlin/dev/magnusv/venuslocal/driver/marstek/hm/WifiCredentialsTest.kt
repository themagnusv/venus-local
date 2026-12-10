package dev.magnusv.venuslocal.driver.marstek.hm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WifiCredentialsTest {
    @Test fun `secured network uses the separator`() =
        assertArrayEquals("Home<.,.>secret".toByteArray(), WifiCredentials.encode("Home", "secret"))

    @Test fun `open network is the bare ssid`() =
        assertArrayEquals("LARA".toByteArray(), WifiCredentials.encode("LARA", null))

    @Test fun `echo and info decode`() {
        assertEquals("Home", WifiCredentials.decodeSsid("Home".toByteArray() + ByteArray(28)))
        assertEquals(
            mapOf("ip" to "192.168.0.111", "gate" to "192.168.0.1", "mask" to "255.255.255.0", "dns" to "192.168.0.200"),
            WifiCredentials.decodeNetwork("ip:192.168.0.111,gate:192.168.0.1,mask:255.255.255.0,dns:192.168.0.200\u0000".toByteArray()),
        )
    }

    @Test(expected = IllegalArgumentException::class) fun `ssid too long is rejected`() {
        WifiCredentials.encode("x".repeat(33), "p")
    }
}
