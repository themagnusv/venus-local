package dev.magnusv.venuslocal.server.api

import dev.magnusv.venuslocal.core.device.capability.DetailKey
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.hubapi.ActivityDto
import dev.magnusv.venuslocal.core.hubapi.AlertDto
import dev.magnusv.venuslocal.core.hubapi.AvailabilityDto
import dev.magnusv.venuslocal.core.hubapi.DeviceDetailsDto
import dev.magnusv.venuslocal.core.hubapi.DeviceInfoDto
import dev.magnusv.venuslocal.core.hubapi.ErrorDto
import dev.magnusv.venuslocal.core.hubapi.IntegrationChangeDto
import dev.magnusv.venuslocal.core.hubapi.IntegrationFieldDto
import dev.magnusv.venuslocal.core.hubapi.IntegrationStatusDto
import dev.magnusv.venuslocal.core.hubapi.IntegrationTestDto
import dev.magnusv.venuslocal.core.hubapi.OutageDto
import dev.magnusv.venuslocal.core.hubapi.PeerDto
import dev.magnusv.venuslocal.core.hubapi.ServerInfoDto
import dev.magnusv.venuslocal.core.hubapi.ServerSettingDto
import dev.magnusv.venuslocal.core.hubapi.ServerSettingsDto
import dev.magnusv.venuslocal.core.hubapi.SettingDto
import dev.magnusv.venuslocal.core.hubapi.ServerSettingValueDto
import dev.magnusv.venuslocal.core.hubapi.SetupFindingDto
import dev.magnusv.venuslocal.server.LogBuffer
import dev.magnusv.venuslocal.server.cloud.CloudActivity
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.alerts.AlertRules
import dev.magnusv.venuslocal.server.hub.api.toDto
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.devices.DeviceHost
import dev.magnusv.venuslocal.server.hub.integrations.IntegrationHost
import dev.magnusv.venuslocal.server.hub.peer.PeerLink
import dev.magnusv.venuslocal.server.hub.setup.SetupCheck
import dev.magnusv.venuslocal.server.hub.status.ServerLife
import dev.magnusv.venuslocal.server.hub.status.SupportPackage
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Settings
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.io.path.isDirectory

/**
 * The server itself, for the setup check, the server page and bug reports:
 *
 * - `GET /api/v2/setup`: whether the setup works, judged from what the batteries do ([SetupCheck])
 * - `GET /api/v2/server`: version, uptime, what runs, history store and size, availability and outages
 * - `GET /api/v2/activity`: per battery, its calls to the stand-in cloud and its broker status
 * - `GET /api/v2/integrations`: every integration found and how it's doing
 * - `GET /api/v2/alerts/active`: what's wrong right now
 * - `GET /api/v2/support?days=7`: a masked zip to attach to a bug report
 * - `GET /api/v2/server/settings`, `PUT /api/v2/server/settings/logKeepHours {"value": 48}`: the
 *   server's settings the web page may change ([ServerSettings]; 409 while `.env` sets one)
 */
class ServerApi(
    private val version: String,
    private val zone: ZoneId,
    private val life: ServerLife,
    private val repository: HistoryRepository,
    private val dataDir: Path,
    /** Null with the stand-in cloud off. */
    private val cloud: CloudActivity?,
    /** Null without the broker. */
    private val gateway: MqttGateway?,
    /** Null without the broker. */
    private val devices: DeviceHost?,
    private val integrations: IntegrationHost,
    private val rules: AlertRules,
    private val setup: SetupCheck,
    private val logs: LogBuffer?,
    /** The server's settings, for the support package; secrets are left out. */
    private val settings: () -> Map<String, String> = System::getenv,
    /** What the web page may change; null leaves the settings and integration-change routes out. */
    private val serverSettings: ServerSettings? = null,
    /** Raw logs exist (the stand-in cloud runs): their retention is a setting then. */
    private val rawLogs: Boolean = true,
    private val role: PairRole = PairRole(),
    /** The second server; null without one. */
    private val peer: (() -> PeerLink.Status)? = null,
    private val sharedAddress: String? = null,
) {
    fun Route.serverRoutes() {
        get("/api/v2/setup") { call.respond(io { findings() }) }
        get("/api/v2/server") { call.respond(io { info() }) }
        get("/api/v2/activity") { call.respond(io { activity() }) }
        get("/api/v2/integrations") { call.respond(integrationStatuses()) }
        get("/api/v2/alerts/active") { call.respond(activeAlerts()) }
        get("/api/v2/support") {
            val days = call.parameters["days"]?.toLongOrNull()?.coerceIn(1, 30) ?: 7
            val zip = io { support(Duration.ofDays(days)) }
            val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(zone).format(Instant.now())
            call.response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "venus-local-support-$stamp.zip").toString())
            call.respondBytes(zip, ContentType.Application.Zip)
        }
        val stored = serverSettings ?: return
        integrationRoutes(stored)
        if (!rawLogs) return
        get("/api/v2/server/settings") { call.respond(settingsDto(stored)) }
        put("/api/v2/server/settings/logKeepHours") {
            when (stored.setLogKeepHours(call.receive<ServerSettingValueDto>().value)) {
                ServerSettings.Change.Ok -> call.respond(settingsDto(stored))
                ServerSettings.Change.Locked -> call.respond(HttpStatusCode.Conflict, ErrorDto("LOG_KEEP_HOURS is set in .env"))
                ServerSettings.Change.OutOfRange -> call.respond(
                    HttpStatusCode.BadRequest,
                    ErrorDto("From ${ServerSettings.MIN_LOG_KEEP_HOURS} to ${ServerSettings.MAX_LOG_KEEP_HOURS} hours"),
                )
            }
        }
    }

    /**
     * - `PUT /api/v2/integrations/{id}` `{"enabled": true, "values": {"NTFY_URL": "…"}}`: stores and starts it again
     * - `POST /api/v2/integrations/{id}/test`: a test message, or whether it is connected
     * - `GET/PUT /api/v2/alerts/kinds` `{"LowBattery": true, …}`: which alert kinds go to integrations
     */
    private fun Route.integrationRoutes(stored: ServerSettings) {
        put("/api/v2/integrations/{id}") {
            val id = call.parameters["id"]!!
            val fields = integrations.fields(id) ?: return@put call.respond(HttpStatusCode.NotFound, ErrorDto("No integration $id"))
            val change = call.receive<IntegrationChangeDto>()
            val known = fields.associateBy { it.name }
            if ((change.values.keys + change.clear).any { it !in known }) return@put call.respond(HttpStatusCode.BadRequest, ErrorDto("$id has no such setting"))
            // A blank secret keeps the stored one (clearing it is asked for by name); the others are taken as they come.
            val values = change.values.filter { (name, v) -> !(known.getValue(name).secret && v.isBlank()) } +
                change.clear.filter { known.getValue(it).secret }.associateWith { "" }
            val changed = values.filter { (name, v) -> stored.value(name) != v.trim().ifBlank { null } }
            if (changed.keys.any { known.getValue(it).required && changed.getValue(it).isBlank() }) {
                return@put call.respond(HttpStatusCode.BadRequest, ErrorDto("A required setting can't be empty; switch it off instead"))
            }
            if (changed.keys.any(stored::locked)) return@put call.respond(HttpStatusCode.Conflict, ErrorDto("Set in .env"))
            // Tried before it is stored: settings it can't start with are refused, not saved.
            val candidate = Settings { name -> changed[name]?.trim()?.ifBlank { null } ?: if (name in changed) null else stored.value(name) }
            integrations.check(id, candidate)?.exceptionOrNull()?.let {
                return@put call.respond(HttpStatusCode.BadRequest, ErrorDto("A setting isn't valid (${it.message})"))
            }
            if (changed.isNotEmpty()) io { stored.setValues(changed) }
            val switched = change.enabled?.takeIf { it != stored.enabled(id) }
            switched?.let { on -> io { stored.setEnabled(id, on) } }
            // Started again only when something changed: Home Assistant would drop its connection for nothing.
            if (changed.isNotEmpty() || switched != null) integrations.restart(id)
            call.respond(integrationStatuses().first { it.id == id })
        }
        post("/api/v2/integrations/{id}/test") {
            val result = integrations.test(call.parameters["id"]!!) ?: return@post call.respond(HttpStatusCode.NotFound, ErrorDto("No such integration"))
            call.respond(IntegrationTestDto(result.ok, result.text))
        }
        get("/api/v2/alerts/kinds") { call.respond(alertKinds(stored)) }
        put("/api/v2/alerts/kinds") {
            val kinds = call.receive<Map<String, Boolean>>()
            if (kinds.keys.any { k -> AlertKind.entries.none { it.name == k } }) return@put call.respond(HttpStatusCode.BadRequest, ErrorDto("Unknown alert kind"))
            io { stored.setSends(kinds) }
            call.respond(alertKinds(stored))
        }
    }

    private fun alertKinds(stored: ServerSettings) = AlertKind.entries.filter { peer != null || it !in PEER_KINDS }.associate { it.name to stored.sends(it.name) }

    private fun settingsDto(stored: ServerSettings) = ServerSettingsDto(
        logKeepHours = ServerSettingDto(stored.logKeepHours, stored.logKeepLocked, ServerSettings.MIN_LOG_KEEP_HOURS, ServerSettings.MAX_LOG_KEEP_HOURS),
    )

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun findings() = setup.run().map { SetupFindingDto(it.id, it.state.name.lowercase(), it.title, it.detail) }

    private fun info(): ServerInfoDto = ServerInfoDto(
        version = version,
        startedAt = life.startedAt.toString(),
        zone = zone.id,
        cloud = cloud != null,
        broker = gateway != null,
        historyStore = repository.kind,
        historyBytes = runCatching { repository.sizeBytes() }.getOrNull(),
        dataBytes = runCatching { folderSize(dataDir) }.getOrNull(),
        logBytes = runCatching { rawLogSize(dataDir) }.getOrNull(),
        availability = AvailabilityDto(
            recordedSince = life.recordedSince.toString(),
            last7Days = life.availability(Duration.ofDays(7)),
            last30Days = life.availability(Duration.ofDays(30)),
            outages = life.outages().take(50).map { OutageDto(it.from.toString(), it.to.toString(), it.length.seconds, it.clean) },
        ),
        peer = peer?.invoke()?.let {
            PeerDto(it.url, role.active, it.reachable, it.lastContact?.toString(), it.version, it.problem, it.catchingUp, it.clockAheadMillis)
        },
        sharedAddress = sharedAddress,
    )

    /** Each recorded battery with its traffic, plus callers the hub doesn't know (another battery, a phone's vendor app). */
    private fun activity(): List<ActivityDto> {
        val batteries = runCatching { repository.devices() }.getOrDefault(emptyList())
        val callers = cloud?.callers().orEmpty()
        // A caller is a battery when it calls from the address the hub recorded; with one of each, they're the same.
        fun callerOf(host: String?) = callers.firstOrNull { it.address == host }
            ?: callers.singleOrNull()?.takeIf { batteries.size == 1 && callers.none { c -> batteries.any { it.host == c.address } } }
        val matched = mutableSetOf<CloudActivity.Caller>()
        val known = batteries.map { battery ->
            val caller = callerOf(battery.host)?.also(matched::add)
            val broker = gateway?.idFor(battery.id, batteries.size)?.let(gateway::status)
            activityOf(caller).copy(
                deviceId = battery.id,
                name = battery.name,
                address = caller?.address ?: battery.host,
                lastBrokerStatus = broker?.at?.let { Instant.ofEpochMilli(it).toString() },
                brokerOnline = broker?.online,
            )
        }
        return known + (callers - matched).map(::activityOf)
    }

    private fun activityOf(caller: CloudActivity.Caller?): ActivityDto {
        if (caller == null) return ActivityDto()
        val upload = if ((caller.last("upload") ?: Instant.MIN) >= (caller.last("api") ?: Instant.MIN)) "upload" else "api"
        return ActivityDto(
            address = caller.address,
            cloudId = caller.cloudId,
            modelCode = caller.modelCode,
            firmware = caller.firmware,
            lastTimeRequest = caller.last("time")?.toString(),
            timeRequestEverySeconds = caller.every("time")?.seconds,
            lastUpload = caller.last(upload)?.toString(),
            uploadEverySeconds = caller.every(upload)?.seconds,
        )
    }

    /** With each one's settings for the page; secrets only as "set". */
    private fun integrationStatuses() = integrations.statuses().map { s ->
        val fields = serverSettings?.let { stored ->
            integrations.fields(s.id).orEmpty().map { f ->
                val value = stored.value(f.name)
                IntegrationFieldDto(f.name, f.secret, f.required, stored.locked(f.name), value != null, value.takeUnless { f.secret }, f.default)
            }
        }.orEmpty()
        IntegrationStatusDto(s.id, s.configured, s.ok, s.text, s.since.toString(), s.enabled, fields)
    }

    private fun activeAlerts(): List<AlertDto> = rules.active().map { it.toDto() }

    private fun support(window: Duration): ByteArray {
        val since = Instant.now().minus(window)
        val hosted = devices?.devices?.value?.values.orEmpty()
        val wifiNames = hosted.mapNotNull { it.device.capabilities.value.get<DeviceDetails>()?.properties?.value?.get(DetailKey.WifiNetwork) }
        val support = SupportPackage(
            known = mapOf(
                "wifi" to wifiNames,
                "topic" to gateway?.ids.orEmpty(),
                "cloud" to cloud?.callers().orEmpty().mapNotNull { it.cloudId },
            ),
        )
        fun <T> json(name: String, serializer: KSerializer<T>, value: T) = support.add(name, pretty.encodeToString(serializer, value))
        support.add("README.txt", README.format(version, Instant.now(), window.toDays()))
        json("server.json", ServerInfoDto.serializer(), info())
        json("setup.json", ListSerializer(SetupFindingDto.serializer()), findings())
        json("activity.json", ListSerializer(ActivityDto.serializer()), activity())
        // How each is doing, without its settings (addresses and users stay out of bug reports).
        json("integrations.json", ListSerializer(IntegrationStatusDto.serializer()), integrationStatuses().map { it.copy(fields = emptyList()) })
        json("alerts-active.json", ListSerializer(AlertDto.serializer()), activeAlerts())
        json("devices.json", ListSerializer(DeviceInfoDto.serializer()), hosted.map { it.toInfo() })
        json("details.json", ListSerializer(DeviceDetailsDto.serializer()), hosted.map { it.toDetails() })
        json(
            "settings.json", ListSerializer(ListSerializer(SettingDto.serializer())),
            hosted.map { h -> h.device.capabilities.value.settings.map { it.toDto(null) } },
        )
        runCatching { repository.events(null, 1000).filter { it.ts.isAfter(since) }.map { it.toDto() } }
            .onSuccess { json("events.json", ListSerializer(dev.magnusv.venuslocal.core.hubapi.EventDto.serializer()), it) }
        incidents(since).forEach { (id, summary) -> support.add("incidents/$id.md", summary) }
        logs?.page(0, 1000)?.lines?.let { lines -> support.add("log.txt", lines.joinToString("\n") { "${it.ts} ${it.text}" }) }
        support.add("settings.txt", settingsText())
        return support.build()
    }

    private fun incidents(since: Instant): List<Pair<String, String>> {
        val dir = dataDir.resolve("incidents").takeIf { it.isDirectory() } ?: return emptyList()
        return Files.list(dir).use { it.toList() }
            .filter { Files.isRegularFile(it.resolve("summary.md")) && Files.getLastModifiedTime(it.resolve("summary.md")).toInstant().isAfter(since) }
            .sortedBy { it.fileName.toString() }
            .map { it.fileName.toString() to Files.readString(it.resolve("summary.md")) }
    }

    /** The settings that shape the server; secrets only say whether they're set. */
    private fun settingsText(): String {
        val env = settings()
        return SETTINGS.joinToString("\n") { name ->
            val value = env[name]
            when {
                value.isNullOrEmpty() -> "$name="
                SECRET.containsMatchIn(name) -> "$name=(set)"
                // URLs can carry credentials or secret topics: keep the scheme and host only.
                value.contains("://") -> "$name=${value.substringBefore("://")}://${value.substringAfter("://").substringBefore('/').substringAfter('@')}/…"
                else -> "$name=$value"
            }
        }
    }

    /** The hourly raw logs (`cloud-*.jsonl`) at the top of the data folder. */
    private fun rawLogSize(dir: Path): Long = Files.list(dir).use { paths ->
        paths.filter { it.fileName.toString().let { n -> n.startsWith("cloud-") && n.endsWith(".jsonl") } }.mapToLong { Files.size(it) }.sum()
    }

    private fun folderSize(dir: Path): Long = Files.walk(dir).use { paths -> paths.filter(Files::isRegularFile).mapToLong { Files.size(it) }.sum() }

    private companion object {
        val pretty = Json { prettyPrint = true; encodeDefaults = true; explicitNulls = false }
        val PEER_KINDS = setOf(AlertKind.OtherServerDown, AlertKind.OtherServerBack)
        val SECRET = Regex("TOKEN|PASSWORD|SECRET|KEY")
        val SETTINGS = listOf(
            "TZ", "CLOUD", "HUB", "COMPOSE_PROFILES", "DATABASE_URL", "MQTT_BROKER", "MQTT_POLL_SECONDS", "MQTT_IDS",
            "POLL_SECONDS", "HUB_LOCAL_API", "LAN_SUBNET", "BATTERIES", "DISCOVER_MINUTES", "API_PORT", "API_TOKEN", "WEB_PASSWORD",
            "ALERT_LOW_BATTERY_PERCENT", "ALERT_OFFLINE_MINUTES", "NTFY_URL", "NTFY_TOKEN", "HA_WEBHOOK_URL", "HA_MQTT_URL",
            "HA_MQTT_USER", "HA_MQTT_PASSWORD", "HA_ALLOW_RISKY", "UNTESTED_ROUTES", "PLUGINS_DIR", "LOG_KEEP_HOURS",
            "ANSWER_TIME", "ANSWER_LEGACY_API", "CAPTURE", "PEER_URL", "PEER_SECRET", "VENUS_VERSION",
        )
        const val README = """Venus Local support package
Version %s, made %s, covering the last %d days.

Addresses, MACs, device ids, the vendor-cloud id, MQTT topic ids and Wi-Fi network names are
replaced by placeholders (ip-1, mac-1, cloud-1, topic-1, wifi-1), the same one for the same value in
every file. Tokens and passwords are never included. Look through it before you attach it.

server.json        version, uptime, history store, availability and outages
setup.json         the setup check
activity.json      each battery's calls to this server and its broker status
integrations.json  Home Assistant, ntfy, webhook and plugins, and how they're doing
alerts-active.json what's wrong right now
devices.json       the batteries, their status and abilities
details.json       firmware parts and network
settings.json      each battery's settings
events.json        alerts in the period
incidents/         battery failures in the period, with what led up to them
log.txt            the newest server log lines
settings.txt       the server's settings
"""
    }
}
