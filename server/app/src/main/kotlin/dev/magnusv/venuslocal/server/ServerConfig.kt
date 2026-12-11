package dev.magnusv.venuslocal.server

import dev.magnusv.venuslocal.server.cloud.Capturable
import java.nio.file.Path
import java.time.ZoneId

/** All settings come from environment variables so the container is configured in compose. */
data class ServerConfig(
    /** Run the cloud stand-in (ports 80/443/8883). Off for a history-only hub. */
    val cloud: Boolean,
    val httpPort: Int,
    val httpsPort: Int,
    val mqttPort: Int,
    /** Local stand-in broker to record messages from, e.g. tcp://mqtt:1883; null = don't record. */
    val mqttBroker: String?,
    /** How often the battery is asked for its data over MQTT, like the vendor cloud does; 0 = never. */
    val mqttPollSeconds: Long,
    /**
     * App device key (Bluetooth MAC, e.g. 0a1b2c3de4f5) to MQTT topic id, for hubs with more than one
     * battery: `MQTT_IDS=0a1b2c3de4f5=a1B2c3D4e5F6g7H8i9J0k1L2,...`. With one battery none is needed.
     */
    val mqttIds: Map<String, String> = emptyMap(),
    /**
     * Hours of raw logs (HTTP calls, MQTT messages, broker log) kept in DATA_DIR; older ones are
     * deleted. Null when `.env` doesn't set it: the web page's value (or 24) applies.
     */
    val logKeepHours: Long?,
    val dataDir: Path,
    val keyStore: Path,
    val keyStorePassword: CharArray,
    val zone: ZoneId,
    /** Answer the time endpoint in local time (what the real cloud does) instead of UTC. */
    val timeLocal: Boolean,
    val answerTime: Boolean,
    /** Acknowledge firmware-148 reporting/config calls instead of 404 (which causes retry storms). */
    val answerLegacyApi: Boolean,
    /** Endpoints whose genuine reply may be fetched once from the vendor cloud (opt-in). */
    val capture: Set<Capturable>,
    /** Real vendor cloud address for captures; by IP because the host names resolve to us. */
    val upstreamIp: String?,
    /** Seconds a plain-HTTP connection stays open after a reply; TLS always holds 25, which firmware 150 needs. */
    val holdSecondsHttp: Long,
) {
    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): ServerConfig = ServerConfig(
            cloud = env["CLOUD"] != "0",
            httpPort = env["HTTP_PORT"]?.toInt() ?: 80,
            httpsPort = env["HTTPS_PORT"]?.toInt() ?: 443,
            mqttPort = env["MQTT_PORT"]?.toInt() ?: 8883,
            mqttBroker = env["MQTT_BROKER"]?.takeIf { it.isNotBlank() },
            mqttPollSeconds = env["MQTT_POLL_SECONDS"]?.toLongOrNull()?.coerceIn(0, 3600) ?: 15,
            mqttIds = env["MQTT_IDS"].orEmpty().split(',').mapNotNull { pair ->
                pair.split('=').takeIf { it.size == 2 && it.all(String::isNotBlank) }?.let { (key, id) -> key.trim().lowercase() to id.trim() }
            }.toMap(),
            logKeepHours = env["LOG_KEEP_HOURS"]?.toLongOrNull()?.coerceIn(1, 24 * 90),
            dataDir = Path.of(env["DATA_DIR"] ?: "/data"),
            keyStore = Path.of(env["KEYSTORE"] ?: "/certs/server.p12"),
            keyStorePassword = (env["KEYSTORE_PASSWORD"] ?: "venus-local").toCharArray(),
            zone = env["TZ"]?.takeIf { it.isNotBlank() }?.let(ZoneId::of) ?: ZoneId.systemDefault(),
            timeLocal = env["TIME_LOCAL"] != "0",
            answerTime = env["ANSWER_TIME"] != "0",
            answerLegacyApi = env["ANSWER_LEGACY_API"] != "0",
            capture = Capturable.parse(env["CAPTURE"]),
            upstreamIp = env["UPSTREAM_IP"]?.takeIf { it.isNotBlank() },
            holdSecondsHttp = env["HOLD_SECONDS_HTTP"]?.toLongOrNull()?.coerceIn(0, 120) ?: 25,
        )
    }
}
