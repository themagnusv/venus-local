package dev.magnusv.venuslocal.driver.marstek.hm

/** DEVICE_INFO (0x04): ASCII `key=value,key=value`. */
internal object DeviceInfo {
    fun parse(payload: ByteArray): Map<String, String> =
        payload.decodeToString()
            .split(',')
            .mapNotNull { pair ->
                val key = pair.substringBefore('=', "").trim()
                val value = pair.substringAfter('=', "").trim('\u0000', ' ')
                if (key.isEmpty() || value.isEmpty()) null else key to value
            }
            .toMap()
}
