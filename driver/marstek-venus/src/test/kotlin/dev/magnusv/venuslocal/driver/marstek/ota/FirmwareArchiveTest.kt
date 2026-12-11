package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.core.device.capability.FirmwareVersion
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmwareArchiveTest {
    private val index = """
        {"devices":{"VNSE3-0":{"model":"Venus E 3.0","firmwares":[
          {"type":"BMS","version":"115","display":"115","beta":false,"file":"firmwares/VNSE3-0/BMS/115/b.bin","size":83968,"sha256":null,"date":null,"noteEN":"","noteDE":""},
          {"type":"Control","version":"401","display":"401","beta":false,"file":"firmwares/VNSE3-0/Control/401/401.bin","size":382976,"sha256":null,"date":"2026-11-24","noteEN":"Ukraine only","noteDE":""},
          {"type":"Control","version":"148","display":"148","beta":false,"file":"firmwares/VNSE3-0/Control/148/148_control.bin","size":366592,"sha256":"7d","date":"2026-08-12","noteEN":"Backup","noteDE":"x"},
          {"type":"Control","version":"1511","display":"151.1","beta":true,"file":"firmwares/VNSE3-0/Control/1511/a b.bin","size":null,"sha256":null,"date":"2026-10-30","noteEN":" ","noteDE":""},
          {"type":"Control","version":"151","display":"151","beta":false,"file":"firmwares/VNSE3-0/Control/151/151.bin","size":378880,"sha256":"a2","date":"2026-09-29","noteEN":"Modbus","noteDE":""}
        ]}}}
    """.trimIndent()

    @Test
    fun listsControlReleasesNewestFirst() {
        val releases = FirmwareArchive("https://example.org/a").parse(index, VenusModel.VenusE3)
        assertEquals(listOf("151.1", "151", "148", "401"), releases.map { it.version.toString() })
        assertTrue(releases[0].beta)
        assertEquals(null, releases[0].notes)
        assertEquals("https://example.org/a/firmwares/VNSE3-0/Control/1511/a%20b.bin", releases[0].url)
        assertEquals(378880L, releases[1].size)
    }

    @Test
    fun specialBuildIsNeitherNewerNorOlder() {
        val ukraine = FirmwareVersion(401)
        assertNull(ukraine.newerThan(FirmwareVersion(151)))
        assertNull(FirmwareVersion(152).newerThan(ukraine))
        assertFalse(ukraine.newerThan(ukraine)!!)
        assertTrue(FirmwareVersion(152).newerThan(FirmwareVersion(1511))!!)
    }

    @Test
    fun unlistedModelHasNoReleases() {
        assertEquals(emptyList<Any>(), FirmwareArchive().parse(index, VenusModel.VenusD))
        assertEquals(emptyList<Any>(), FirmwareArchive().parse(index, VenusModel.VenusE))
    }
}
