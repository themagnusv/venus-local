package dev.magnusv.venuslocal.driver.marstek.features

import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusA
import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusD
import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusE
import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusE3

/** Models with Bluetooth; the C is Wi-Fi only. */
internal val BLUETOOTH_MODELS = setOf(VenusE3, VenusA, VenusD, VenusE)

/** Models with the newer Bluetooth command set (docs/ble-protocol.md §1.4). */
internal val MODERN_BLUETOOTH = setOf(VenusE3, VenusA, VenusD)

/** Wi-Fi "SYS" commands (Open API Rev 3.1.2 §3.8) arrived with firmware 150. They're write-only. */
internal const val SYS_FIRMWARE = 150
