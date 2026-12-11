package dev.magnusv.venuslocal.server.hub.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class SupportPackageTest {
    @Test fun `identifiers are masked the same way in every file`() {
        val support = SupportPackage(known = mapOf("wifi" to listOf("Home"), "topic" to listOf("a1B2c3D4e5F6g7H8i9J0k1L2")))
        support.add(
            "log.txt",
            "mqtt marstek_energy/VNSE3-0/App/a1B2c3D4e5F6g7H8i9J0k1L2/ctrl cd=59 from 192.168.0.101\n" +
                "mqtt poll of a1B2c3D4e5F6g7H8i9J0k1L2 failed\n" +
                "time uid=123456789012345678901234 wifi_n=Home device 0a1b2c3de4f5 BLE 0A:1B:2C:3D:E4:F5 local 127.0.0.1",
        )
        support.add("devices.json", """{"id":"0a1b2c3de4f5","host":"192.168.0.101"}""")
        val files = ZipInputStream(ByteArrayInputStream(support.build())).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString() }
        }
        val log = files.getValue("log.txt")
        assertEquals(
            "mqtt marstek_energy/VNSE3-0/App/topic-1/ctrl cd=59 from ip-1\n" +
                "mqtt poll of topic-1 failed\n" +
                "time uid=cloud-1 wifi_n=wifi-1 device mac-1 BLE mac-1 local 127.0.0.1",
            log,
        )
        assertEquals("""{"id":"mac-1","host":"ip-1"}""", files.getValue("devices.json"))
        files.values.forEach { text -> assertFalse(text, text.contains("192.168.0.101") || text.contains("Home") || text.contains("0a1b2c3de4f5")) }
        assertTrue(log.contains("VNSE3-0"))
    }
}
