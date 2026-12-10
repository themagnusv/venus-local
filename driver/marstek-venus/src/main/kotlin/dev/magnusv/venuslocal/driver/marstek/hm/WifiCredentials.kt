package dev.magnusv.venuslocal.driver.marstek.hm

/**
 * Payload of SET_WIFI (0x05): the SSID, then `<.,.>` and the password for secured networks.
 * Observed in a Bluetooth capture of the vendor app on a Venus E 3.0 (Control 148); an open
 * network is sent as the bare SSID.
 */
internal object WifiCredentials {
    private val SEPARATOR = "<.,.>".toByteArray(Charsets.US_ASCII)
    const val MAX_SSID_BYTES = 32
    const val MAX_PASSWORD_BYTES = 63

    fun encode(ssid: String, password: String?): ByteArray {
        val s = ssid.toByteArray(Charsets.UTF_8)
        require(s.isNotEmpty() && s.size <= MAX_SSID_BYTES) { "Network name must be 1–32 bytes" }
        val p = password.orEmpty().toByteArray(Charsets.UTF_8)
        require(p.size <= MAX_PASSWORD_BYTES) { "Password must be at most 63 bytes" }
        require(!ssid.contains("<.,.>") && !password.orEmpty().contains("<.,.>")) { "Unsupported character sequence" }
        return if (p.isEmpty()) s else s + SEPARATOR + p
    }

    /** SSID from WIFI_INFO (0x08) or the zero-padded SET_WIFI echo. */
    fun decodeSsid(payload: ByteArray): String = payload.decodeToString().trimEnd('\u0000').trim()

    /** `ip:192.168.0.111,gate:…,mask:…,dns:…` from NETWORK_INFO (0x24). */
    fun decodeNetwork(payload: ByteArray): Map<String, String> = payload.decodeToString().trimEnd('\u0000')
        .split(',')
        .mapNotNull { part -> part.substringBefore(':', "").takeIf { it.isNotBlank() }?.let { it to part.substringAfter(':').trim() } }
        .toMap()
}
