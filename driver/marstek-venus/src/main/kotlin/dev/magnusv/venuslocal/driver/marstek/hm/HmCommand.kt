package dev.magnusv.venuslocal.driver.marstek.hm

/** Command bytes of the Bluetooth ("HM") protocol. See docs/ble-protocol.md §3. */
internal object HmCommand {
    const val STATE = 0x03
    const val DEVICE_INFO = 0x04
    const val FACTORY_RESET = 0x06
    const val SET_WIFI = 0x05
    const val WIFI_INFO = 0x08
    const val SET_WORK_MODE = 0x09
    const val GET_WORK_MODE_SETTINGS = 0x0A
    const val SET_TIME = 0x0B
    const val BACKUP_POWER = 0x0F
    const val POWER_CLASS = 0x15
    const val CHARGE_LIMIT = 0x16
    const val DISCHARGE_LIMIT = 0x17
    const val NETWORK_INFO = 0x24
    const val LOCAL_API = 0x28
    const val PEAK_SHAVING = 0x29
    const val SURPLUS_FEED_IN = 0x41
    const val BLUETOOTH = 0x53
    const val DEPTH_OF_DISCHARGE = 0x54
    const val SELF_CONTROL_OFFSET = 0x55
    const val LED = 0x59
}
