package dev.magnusv.venuslocal.server.hub.peer

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Duration
import java.time.Instant
import java.util.Base64

/**
 * Lets a second machine set itself up from this one. The installer opens an invitation by writing
 * [INVITE] into the data folder: a one-time code, until when it holds, and the settings the pair will
 * have. The second machine asks with the code and gets the settings and certificates, sealed with it;
 * then the invitation is gone and [JOINED] holds that machine's address, for the installer waiting here.
 */
class PeerJoin(
    private val dataDir: Path,
    private val certsDir: Path,
    private val log: (String) -> Unit,
    private val env: () -> Map<String, String> = System::getenv,
    private val clock: () -> Instant = Instant::now,
) {
    @Serializable
    internal data class Ask(val address: String)

    @Serializable
    internal data class Welcome(val settings: Map<String, String>, val certs: Map<String, String>)

    /** The reply to a sealed request; null without an open invitation, or when it isn't sealed with its code. */
    @Synchronized
    fun serve(sealed: ByteArray): ByteArray? {
        val file = dataDir.resolve(INVITE)
        val invite = runCatching { Files.readAllLines(file) }.getOrNull()?.let(::parse) ?: return null
        val code = invite[CODE]?.takeIf { it.length >= MIN_CODE } ?: return null
        val until = invite[EXPIRES]?.toLongOrNull() ?: return null
        if (clock().epochSecond >= until) {
            Files.deleteIfExists(file)
            return null
        }
        val seal = PeerSeal(code)
        val ask = seal.openRequest(sealed)?.let { runCatching { Json.decodeFromString<Ask>(it.decodeToString()) }.getOrNull() } ?: return null
        if (!IPV4.matches(ask.address)) return null
        val settings = env().filter { (key, value) -> key in PASSED_ON && value.isNotBlank() } + (invite - setOf(CODE, EXPIRES))
        val certs = CERTS.associateWith { Base64.getEncoder().encodeToString(Files.readAllBytes(certsDir.resolve(it))) }
        val reply = seal.sealReply(Json.encodeToString(Welcome(settings, certs)).toByteArray(), sealed)
        Files.delete(file)
        Files.writeString(dataDir.resolve(JOINED), ask.address + "\n")
        log("peer: ${ask.address} joined as the second server")
        return reply
    }

    companion object {
        const val PATH = "/api/v1/peer/join"
        const val MAX_REQUEST = 4 * 1024
        internal const val INVITE = "peer-invite"
        internal const val JOINED = "peer-joined"
        internal const val CODE = "CODE"
        internal const val EXPIRES = "EXPIRES"
        private const val MIN_CODE = 16
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        private val CERTS = listOf("server.p12", "mqtt-cert.pem", "mqtt-key.pem")

        /** What both servers need the same. The rest of `.env` is about the one machine. */
        private val PASSED_ON = setOf(
            "TZ", "API_TOKEN", "WEB_PASSWORD", "WEB_PORT", "LAN_SUBNET", "UPSTREAM_DNS", "BATTERY_MQTT_HOST", "COMPOSE_PROFILES", "VENUS_TAG",
            "HA_MQTT_URL", "HA_MQTT_USER", "HA_MQTT_PASSWORD", "HA_ALLOW_RISKY", "HA_WEBHOOK_URL",
            "ALERT_LOW_BATTERY_PERCENT", "ALERT_OFFLINE_MINUTES", "NTFY_URL", "NTFY_TOKEN",
            "TELEGRAM_BOT_TOKEN", "TELEGRAM_CHAT_ID", "PUSHOVER_TOKEN", "PUSHOVER_USER", "KEYSTORE_PASSWORD", "MQTT_IDS",
        )

        private fun parse(lines: List<String>): Map<String, String> =
            lines.filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

        /**
         * The second machine's side (`join URL CODE ADDRESS` as the container's command): stores the
         * certificates in [certsDir] and returns the settings.
         */
        fun ask(url: String, code: String, address: String, certsDir: Path): Map<String, String> {
            val seal = PeerSeal(code)
            val sealed = seal.sealRequest(Json.encodeToString(Ask(address)).toByteArray())
            val response = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build().send(
                HttpRequest.newBuilder(URI("${url.trimEnd('/')}$PATH")).timeout(Duration.ofSeconds(20))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(sealed)).build(),
                HttpResponse.BodyHandlers.ofByteArray(),
            )
            when (response.statusCode()) {
                200 -> Unit
                403 -> error("The first server doesn't take this code: it's used up, older than 15 minutes, or not copied whole")
                else -> error("The first server answers with an error (${response.statusCode()})")
            }
            val welcome = seal.openReply(response.body(), sealed)?.let { Json.decodeFromString<Welcome>(it.decodeToString()) }
                ?: error("The answer isn't from the first server")
            Files.createDirectories(certsDir)
            for (name in CERTS) {
                val content = Base64.getDecoder().decode(welcome.certs[name] ?: error("The first server sent no $name"))
                val temp = certsDir.resolve("$name.tmp")
                Files.write(temp, content)
                Files.move(temp, certsDir.resolve(name), StandardCopyOption.REPLACE_EXISTING)
            }
            return welcome.settings
        }
    }
}
