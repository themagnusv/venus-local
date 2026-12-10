package dev.magnusv.venuslocal.driver.marstek

/**
 * Hardware variants of the Venus family and their fixed properties.
 * Sources: docs/ble-protocol.md §1.4, §3.8, §3.16; Marstek Open API Rev 3.1.2, https://static-eu.marstekcloud.com/ems/resource/agreement/MarstekDeviceOpenApi.pdf ch. 4.
 */
enum class VenusModel(
    val displayName: String,
    /** Middle part of the BLE name, `MST_<code>_xxxx`. */
    val bleCode: String?,
    /** `device` value reported by the Wi-Fi API. */
    val apiName: String,
    val powerClasses: List<Int>,
    val depthOfDischarge: IntRange,
    val maxPower: Int,
    /** Nominal capacity of one unit in Wh; used when the device doesn't report it. */
    val capacityWh: Int?,
    val hasSolar: Boolean = false,
) {
    VenusE3("Venus E 3.0", "VNSE3", "VenusE 3.0", listOf(600, 800, 2500), 30..88, 2500, capacityWh = 5120),
    VenusA("Venus A", "VNSA", "VenusA", listOf(800, 1200, 1500), 30..88, 1500, capacityWh = null, hasSolar = true),
    VenusD("Venus D", "VNSD", "VenusD", listOf(800, 2200, 2500), 30..88, 2500, capacityWh = null, hasSolar = true),
    VenusE("Venus E", "ACCP", "VenusE", listOf(800, 2500), 30..90, 2500, capacityWh = 5120),
    VenusC("Venus C", null, "VenusC", listOf(800, 2500), 30..88, 2500, capacityWh = 2560),
    ;

    companion object {
        /**
         * Longest match first, so "VenusE 3.0" isn't mistaken for "VenusE". Spaces are ignored:
         * Control 151 reports "VenusE3.0" where 148 reported "VenusE 3.0".
         */
        fun fromApiName(name: String): VenusModel? {
            val compact = name.replace(" ", "")
            return entries.sortedByDescending { it.apiName.length }.firstOrNull { compact.startsWith(it.apiName.replace(" ", "")) }
        }

        fun fromBleName(name: String): VenusModel? {
            val code = name.removePrefix("MST_").substringBefore('_')
            return entries.firstOrNull { it.bleCode == code }
        }
    }
}
