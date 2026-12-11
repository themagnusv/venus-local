package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.core.device.capability.FirmwareProblem
import dev.magnusv.venuslocal.core.device.capability.FirmwareVersion
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class FirmwareAnalysisTest {
    /** Laid out like a real E 3.0 control image: own tag early, family table near the end, FF FF trailer. */
    private fun controlImage(ownTag: String = "VNSEE3-0", trailer: Int = 0xFF, size: Int = 64 * 1024): ByteArray {
        val b = ByteArray(size) { (it * 7).toByte() }
        ownTag.toByteArray().copyInto(b, 0x18C4)
        "VNSA-0\u0000\u0000VNSD-0".toByteArray().copyInto(b, size - 4096)
        b[size - 2] = trailer.toByte()
        b[size - 1] = trailer.toByte()
        return b
    }

    @Test
    fun acceptsOwnControlImage() {
        val a = FirmwareAnalysis.of(controlImage())
        assertEquals(FirmwarePart.Control, a.part)
        assertEquals(VenusModel.VenusE3, a.model)
        assertNull(a.problemFor(VenusModel.VenusE3))
    }

    @Test
    fun refusesOtherModelsAndParts() {
        assertEquals(FirmwareProblem.OtherModel, FirmwareAnalysis.of(controlImage()).problemFor(VenusModel.VenusD))
        assertEquals(FirmwareProblem.OtherModel, FirmwareAnalysis.of(controlImage(ownTag = "VNSD-0")).problemFor(VenusModel.VenusE3))
        assertEquals(FirmwareProblem.OtherPart, FirmwareAnalysis.of(controlImage(trailer = 0x33)).problemFor(VenusModel.VenusE3))
        assertEquals(FirmwareProblem.OtherPart, FirmwareAnalysis.of(controlImage(trailer = 0x44)).problemFor(VenusModel.VenusE3))
        val tiny = ByteArray(1000).also { "VNSEE3-0".toByteArray().copyInto(it, 10); it[998] = -1; it[999] = -1 }
        assertEquals(FirmwareProblem.NotFirmware, FirmwareAnalysis.of(tiny).problemFor(VenusModel.VenusE3))
        val noTrailer = controlImage().also { it[it.size - 1] = 0x12 }
        assertEquals(FirmwareProblem.NotFirmware, FirmwareAnalysis.of(noTrailer).problemFor(VenusModel.VenusE3))
    }

    @Test
    fun imageWithoutTagIsRefused() {
        val b = ByteArray(64 * 1024).also { it[it.size - 1] = -1; it[it.size - 2] = -1 }
        assertEquals(FirmwareProblem.OtherModel, FirmwareAnalysis.of(b).problemFor(VenusModel.VenusE3))
    }

    @Test
    fun checksumIsOnesComplementOfByteSum() {
        assertEquals(0xFFFFFFFFL, FirmwareAnalysis.checksum(ByteArray(10)))
        assertEquals(0xFFFFFFFFL - 0x1FE, FirmwareAnalysis.checksum(byteArrayOf(-1, -1)))
    }

    @Test
    fun versionFromFileName() {
        assertEquals(FirmwareVersion(151), FirmwareAnalysis.versionFromName("151_control_VNSE3-0_ems_app_0151_0928_094421.bin"))
        assertEquals(FirmwareVersion(148), FirmwareAnalysis.versionFromName("/x/control_VNSE3-0_app_0148_0331_093751.bin"))
        assertEquals(FirmwareVersion(1476), FirmwareAnalysis.versionFromName("app_1476_0312_182736.bin"))
        assertNull(FirmwareAnalysis.versionFromName("firmware.bin"))
    }

    @Test
    fun versionsOrderBetasWithinTheirLine() {
        val sorted = listOf(1511, 148, 151, 1476, 147).map(::FirmwareVersion).sorted().map { it.toString() }
        assertEquals(listOf("147", "147.6", "148", "151", "151.1"), sorted)
    }

    /**
     * Real archive images, which stay out of the repository: set VENUS_FIRMWARE_DIR to a folder with
     * E 3.0 images named as in the archive (`151_control_…`, `115_bms_…`, `119_micro_…`).
     */
    @Test
    fun realImages() {
        val dir = System.getenv("VENUS_FIRMWARE_DIR")?.let(::File)
        assumeTrue(dir?.isDirectory == true)
        val files = dir!!.listFiles { f -> f.extension == "bin" }.orEmpty()
        assumeTrue(files.isNotEmpty())
        files.forEach { f ->
            val expected = when {
                "_control_" in f.name -> null
                else -> FirmwareProblem.OtherPart
            }
            assertEquals(f.name, expected, FirmwareAnalysis.of(f.readBytes()).problemFor(VenusModel.VenusE3))
            if (expected == null) assertEquals(f.name, FirmwareProblem.OtherModel, FirmwareAnalysis.of(f.readBytes()).problemFor(VenusModel.VenusA))
        }
    }
}
