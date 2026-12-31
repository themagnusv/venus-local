package dev.magnusv.venuslocal.server.hub

/**
 * Settings of the home hub (history, statistics, alerts). HUB=0 switches it off, so the server runs as
 * a plain cloud stand-in.
 */
data class HubConfig(
    val databaseUrl: String,
    val databaseUser: String,
    val databasePassword: String,
    /** Extra batteries to record, as `host` or `host:port`; only needed where discovery can't reach them. */
    val batteries: List<BatteryAddress>,
    /** Search the LAN for batteries this often (minutes); 0 = only BATTERIES. */
    val discoverMinutes: Long,
    /**
     * Network to search for batteries, and for a battery that DHCP gave a new address. Null: the /24
     * around configured batteries and around batteries recorded before.
     */
    val lanSubnet: Subnet?,
    /** Seconds between readings. The battery is shared with the phone app, so go easy on it. */
    val pollSeconds: Long,
    /**
     * Poll the batteries' local API even when their MQTT status is available (HUB_LOCAL_API=1).
     * Off by default: the hub then reads a battery only through the broker.
     */
    val localApi: Boolean = false,
    val apiPort: Int,
    /** Optional bearer token for the HTTP API. */
    val apiToken: String?,
    /** Optional password a browser signs in with besides the token (WEB_PASSWORD). */
    val webPassword: String? = null,
    /** Also offer controls on routes not yet verified on hardware through API v2 (UNTESTED_ROUTES=1). */
    val untestedRoutes: Boolean = false,
    val alerts: AlertSettings,
    /** Integration plugins (JARs) to load besides the built-in ones; each reads its own settings. */
    val pluginsDir: java.nio.file.Path? = null,
    /** A second server for the same batteries (PEER_URL, PEER_SECRET). */
    val peer: Peer? = null,
    /** The address that moves between the two servers (SHARED_ADDRESS); the battery and the app use it. */
    val sharedAddress: String? = null,
) {
    /** The API's port on the shared address: the one the two servers find each other on, which can differ from [apiPort] behind a proxy. */
    val sharedPort: Int get() = peer?.let { java.net.URI(it.url) }?.let { if (it.port > 0) it.port else if (it.scheme == "https") 443 else 80 } ?: apiPort

    data class Peer(val url: String, val secret: String) {
        override fun toString() = url
    }

    data class BatteryAddress(val host: String, val port: Int?) {
        /** The network to search when the battery moves: [lanSubnet] or the /24 around [host]. */
        fun subnet(lanSubnet: Subnet?): Subnet? = lanSubnet ?: Subnet.parse("$host/24")
    }

    /** An IPv4 network, e.g. `192.168.0.0/24`. */
    data class Subnet(val address: String, val prefixLength: Int) {
        override fun toString() = "$address/$prefixLength"

        companion object {
            private val CIDR = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})(?:/(\d{1,2}))?$""")

            /** `a.b.c.d/n` with n from 24 to 30 (a bare address is taken as its /24); null otherwise. Sweeps stay quick that way. */
            fun parse(raw: String?): Subnet? {
                val m = CIDR.matchEntire(raw?.trim().orEmpty()) ?: return null
                val octets = m.groupValues.subList(1, 5).map { it.toInt() }
                if (octets.any { it > 255 }) return null
                val prefix = m.groupValues[5].ifEmpty { "24" }.toInt().takeIf { it in 24..30 } ?: return null
                val value = octets.fold(0L) { acc, o -> (acc shl 8) or o.toLong() }
                val network = value and ((0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL)
                val address = (3 downTo 0).joinToString(".") { ((network shr (it * 8)) and 0xFF).toString() }
                return Subnet(address, prefix)
            }
        }
    }

    data class AlertSettings(
        /** Alert when the charge drops to this percentage or below. 0 disables it. */
        val lowBatteryPercent: Int,
        /** Alert when the battery hasn't answered for this long. */
        val offlineMinutes: Long,
    )

    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): HubConfig? {
            if (env["HUB"] == "0") return null
            // Without a database server, history goes into a SQLite file next to the logs.
            val url = env["DATABASE_URL"]?.takeIf { it.isNotBlank() }
                ?: "jdbc:sqlite:${env["DATA_DIR"]?.takeIf { it.isNotBlank() } ?: "/data"}/history.db"
            val peer = peerOf(env["PEER_URL"], env["PEER_SECRET"])
            require(peer == null || !env["MQTT_BROKER"].isNullOrBlank() && env["CLOUD"] != "0") { "PEER_URL needs MQTT_BROKER: two servers share batteries over the broker only" }
            return HubConfig(
                databaseUrl = url,
                databaseUser = env["DATABASE_USER"] ?: "venus",
                databasePassword = env["DATABASE_PASSWORD"] ?: "",
                batteries = parseBatteries(env["BATTERIES"]),
                discoverMinutes = env["DISCOVER_MINUTES"]?.toLongOrNull()?.coerceIn(0, 1440) ?: 5,
                lanSubnet = env["LAN_SUBNET"]?.takeIf { it.isNotBlank() }?.let { raw ->
                    Subnet.parse(raw) ?: null.also { System.err.println("LAN_SUBNET ignored, not an IPv4 network: $raw") }
                },
                pollSeconds = env["POLL_SECONDS"]?.toLongOrNull()?.coerceIn(5, 600) ?: 30,
                localApi = env["HUB_LOCAL_API"] == "1",
                apiPort = env["API_PORT"]?.toIntOrNull() ?: 8080,
                apiToken = env["API_TOKEN"]?.takeIf { it.isNotBlank() },
                webPassword = env["WEB_PASSWORD"]?.takeIf { it.isNotBlank() },
                untestedRoutes = env["UNTESTED_ROUTES"] == "1",
                alerts = AlertSettings(
                    lowBatteryPercent = env["ALERT_LOW_BATTERY_PERCENT"]?.toIntOrNull()?.coerceIn(0, 100) ?: 20,
                    offlineMinutes = env["ALERT_OFFLINE_MINUTES"]?.toLongOrNull()?.coerceAtLeast(1) ?: 10,
                ),
                pluginsDir = java.nio.file.Path.of(env["PLUGINS_DIR"]?.takeIf { it.isNotBlank() } ?: "/plugins"),
                peer = peer,
                sharedAddress = env["SHARED_ADDRESS"]?.trim()?.takeIf { it.isNotEmpty() },
            )
        }

        /** Both or neither; a server that thinks it is alone would ask the batteries next to the other one. */
        fun peerOf(url: String?, secret: String?): Peer? {
            val address = url?.trim()?.trimEnd('/').orEmpty()
            if (address.isEmpty() && secret.isNullOrBlank()) return null
            require(address.startsWith("http://") || address.startsWith("https://")) { "PEER_URL: the other server's address expected, e.g. http://192.168.0.11:8081" }
            require((secret?.trim()?.length ?: 0) >= MIN_SECRET) { "PEER_SECRET: the same secret on both servers, at least $MIN_SECRET characters" }
            return Peer(address, secret!!.trim())
        }

        private const val MIN_SECRET = 16

        fun parseBatteries(raw: String?): List<BatteryAddress> = raw.orEmpty()
            .split(',', ' ', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { entry ->
                val host = entry.substringBefore(':')
                val port = entry.substringAfter(':', "").toIntOrNull()
                BatteryAddress(host, port)
            }
    }
}
