package dev.magnusv.venuslocal.driver.marstek.ota

import dev.magnusv.venuslocal.core.device.capability.FirmwareProblem
import dev.magnusv.venuslocal.core.device.capability.FirmwareVersion
import dev.magnusv.venuslocal.driver.marstek.VenusModel

/** Which part of the battery an image is for, by its last two bytes (docs/ble-protocol.md §5.1). */
internal enum class FirmwarePart(val typeFlag: Int) {
    Control(0x00),
    Mppt(0x02),
    Bms(0x03),
    Inverter(0x04),
}

/** What can be told about a firmware image before sending it. */
internal class FirmwareAnalysis(
    val size: Int,
    /** Ones' complement of the 32-bit byte sum; the battery checks it after the transfer. */
    val checksum: Long,
    val part: FirmwarePart?,
    /** From the image's own model tag; null if it has none. */
    val model: VenusModel?,
) {
    /**
     * Why [image] mustn't be installed on [target], or null if it may. Only control images are
     * accepted, and only with the target's own model tag: the battery checks neither (its model
     * check reads its own memory, not the image), so this is the only guard.
     */
    fun problemFor(target: VenusModel): FirmwareProblem? = when {
        size < MIN_SIZE || size > MAX_SIZE -> FirmwareProblem.NotFirmware
        part == null -> FirmwareProblem.NotFirmware
        part != FirmwarePart.Control -> FirmwareProblem.OtherPart
        model != target -> FirmwareProblem.OtherModel
        else -> null
    }

    companion object {
        const val MIN_SIZE = 16 * 1024
        const val MAX_SIZE = 2 * 1024 * 1024

        /** Model tags as they appear in images; E 3.0 control images carry `VNSEE3-0`. */
        private val TAGS = listOf(
            "VNSA" to VenusModel.VenusA,
            "VNSD" to VenusModel.VenusD,
            "VNSE" to VenusModel.VenusE3,
            "MST_ACCP" to VenusModel.VenusE,
        )

        fun of(bytes: ByteArray) = FirmwareAnalysis(bytes.size, checksum(bytes), part(bytes), model(bytes))

        fun checksum(bytes: ByteArray): Long {
            var sum = 0L
            for (b in bytes) sum += b.toLong() and 0xFF
            return sum.inv() and 0xFFFFFFFFL
        }

        private fun part(bytes: ByteArray): FirmwarePart? {
            if (bytes.size < 2) return null
            val a = bytes[bytes.size - 2].toInt() and 0xFF
            val b = bytes[bytes.size - 1].toInt() and 0xFF
            if (a != b) return null
            return when (a) {
                0xFF, 0x00 -> FirmwarePart.Control
                0x22 -> FirmwarePart.Mppt
                0x33 -> FirmwarePart.Bms
                0x44 -> FirmwarePart.Inverter
                else -> null
            }
        }

        /**
         * The image's own tag is the first one: control images also list the whole family in a table
         * near their end.
         */
        private fun model(bytes: ByteArray): VenusModel? {
            val text = String(bytes, Charsets.ISO_8859_1)
            return TAGS.map { (tag, model) -> text.indexOf(tag) to model }
                .filter { it.first >= 0 }
                .minByOrNull { it.first }
                ?.second
        }

        /**
         * Version from a file name: archive files start with it (`151_control_…`), vendor files
         * carry it as `app_0151_`.
         */
        fun versionFromName(name: String?): FirmwareVersion? {
            if (name == null) return null
            val base = name.substringAfterLast('/')
            val match = LEADING.find(base) ?: APP.find(base) ?: return null
            return FirmwareVersion.parse(match.groupValues[1])
        }

        private val LEADING = Regex("""^(\d{3,4})_""")
        private val APP = Regex("""app_(\d{4})_""")
    }
}
