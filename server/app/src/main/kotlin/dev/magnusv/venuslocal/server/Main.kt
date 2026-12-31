package dev.magnusv.venuslocal.server

import dev.magnusv.venuslocal.core.device.driver.HubDevice
import dev.magnusv.venuslocal.driver.marstek.MarstekVenusDriver
import dev.magnusv.venuslocal.server.api.DeviceApi
import dev.magnusv.venuslocal.server.api.ServerApi
import dev.magnusv.venuslocal.server.api.ServerSettings
import dev.magnusv.venuslocal.server.api.auth.ApiAuth
import dev.magnusv.venuslocal.server.cloud.BackupStore
import dev.magnusv.venuslocal.server.cloud.CaptureStore
import dev.magnusv.venuslocal.server.cloud.CloudActivity
import dev.magnusv.venuslocal.server.cloud.CloudEndpoint
import dev.magnusv.venuslocal.server.cloud.IncidentRecorder
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.MqttProbe
import dev.magnusv.venuslocal.server.cloud.MqttRecorder
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.cloud.TelemetryLog
import dev.magnusv.venuslocal.server.cloud.UpstreamFetcher
import dev.magnusv.venuslocal.server.hub.HubCollector
import dev.magnusv.venuslocal.server.hub.HubConfig
import dev.magnusv.venuslocal.server.hub.alerts.AlertRules
import dev.magnusv.venuslocal.server.hub.api.HubApi
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.db.SqliteHistoryRepository
import dev.magnusv.venuslocal.server.hub.devices.DeviceHost
import dev.magnusv.venuslocal.server.hub.devices.GatewayRelay
import dev.magnusv.venuslocal.server.hub.devices.LiveReadings
import dev.magnusv.venuslocal.server.hub.integrations.IntegrationHost
import dev.magnusv.venuslocal.server.hub.peer.PeerJoin
import dev.magnusv.venuslocal.server.hub.peer.PeerLink
import dev.magnusv.venuslocal.server.hub.setup.SetupCheck
import dev.magnusv.venuslocal.server.hub.setup.SharedAddress
import dev.magnusv.venuslocal.server.hub.status.ServerLife
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Severity
import dev.magnusv.venuslocal.server.tls.LegacyTls
import dev.magnusv.venuslocal.transport.udp.UdpTraffic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.IOException
import java.net.ServerSocket
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.system.exitProcess

/** A caller of the stand-in cloud counts as present for this long; batteries call every few minutes. */
private val CALLERS_RECENT = Duration.ofMinutes(15)
private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

/** What the console printed lately, for `GET /api/v1/log`. */
private val recent = LogBuffer()

/** Prints [line]; the log buffer keeps [full] instead when the console gets a shortened version. */
private fun log(line: String, full: String = line) {
    println("${LocalDateTime.now().format(stamp)} $line")
    recent.add(full)
}

fun main(args: Array<String>) {
    if (args.firstOrNull() == "join") return join(args.drop(1))
    val config = ServerConfig.fromEnvironment()
    val hub = HubConfig.fromEnvironment()
    val role = PairRole(paired = hub?.peer != null)
    // What the web page may change, with the .env rule.
    val settings = ServerSettings(config.dataDir.resolve("settings.json"), config.logKeepHours) { System.getenv(it) }
    // Shared: the cloud serves backups to the battery, the hub API keeps them in line with it.
    val backups = if (config.cloud) BackupStore(config.dataDir.resolve("backups")) else null
    // Incidents found in the cloud's log become hub events once the hub runs.
    val incidentEvents = AtomicReference<((IncidentRecorder.Incident) -> Unit)?>(null)
    val cloud = if (config.cloud) startCloud(config, settings, backups!!, role) { incident -> incidentEvents.get()?.invoke(incident) }
    else null.also { log("cloud stand-in: off (CLOUD=0)") }
    val mqtt = cloud?.gateway

    if (hub == null) log("hub: off (HUB=0)")
    else runCatching { startHub(hub, config.zone, backups, mqtt, cloud?.activity, config.dataDir, config.keyStore, settings, incidentEvents, role, ::log) }
        .onFailure {
            // The stand-in's threads would keep a server without its hub running: exit, to be started again.
            log("hub: start failed: $it")
            exitProcess(1)
        }

    // Everything runs on background threads; keep the process alive.
    CountDownLatch(1).await()
}

/** `join URL CODE ADDRESS`: fetches the pair's settings and certificates from the first server; the settings go to stdout as KEY=value. */
private fun join(args: List<String>) {
    require(args.size == 3) { "join URL CODE ADDRESS" }
    try {
        val certs = Path.of(System.getenv("KEYSTORE") ?: "/certs/server.p12").parent
        PeerJoin.ask(args[0], args[1], args[2], certs).toSortedMap().forEach { (key, value) -> println("$key=$value") }
    } catch (e: IOException) {
        System.err.println("The first server doesn't answer at ${args[0]} (${e.javaClass.simpleName})")
        exitProcess(1)
    } catch (e: IllegalStateException) {
        System.err.println(e.message)
        exitProcess(1)
    }
}

/** History, statistics and alerts. Runs next to the cloud stand-in in the same process. */
private fun startHub(
    config: HubConfig,
    zone: ZoneId,
    backups: BackupStore?,
    mqtt: MqttGateway?,
    activity: CloudActivity?,
    dataDir: Path,
    keyStore: Path,
    settings: ServerSettings,
    incidentEvents: AtomicReference<((IncidentRecorder.Incident) -> Unit)?>,
    role: PairRole,
    log: (String) -> Unit,
) {
    // The server's own life, so outages of the server aren't taken for the battery's.
    val life = ServerLife(dataDir).also { it.start() }
    val repository = HistoryRepository.open(config.databaseUrl, config.databaseUser, config.databasePassword)
    log("hub: history in ${if (repository is SqliteHistoryRepository) config.databaseUrl.removePrefix("jdbc:sqlite:") else "PostgreSQL"}")
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val readings = LiveReadings()
    // Created below; removing a battery also stops its recording there.
    var collector: HubCollector? = null
    // Batteries on the broker can be controlled through API v2 and integrations, with the same driver as the app.
    val devices = mqtt?.let { gateway ->
        val known = { runCatching { repository.devices().size }.getOrDefault(0) }
        val batteries = suspend {
            repository.devices().map { HubDevice(it.id, it.name, it.model, it.host, it.firmware, it.lastSeen) }
        }
        DeviceHost(
            MarstekVenusDriver(), GatewayRelay(gateway, known, log), batteries, scope, log,
            renameRecord = { id, name -> repository.rename(id, name) },
            forgetRecord = { id -> collector?.forget(id); repository.deleteDevice(id) },
            untested = config.untestedRoutes,
            readings = readings,
        )
            .also { it.start() }
    }
    // Integrations read .env first, then what the web page stored; switched off or alert kinds left out there too.
    val integrations = IntegrationHost(
        devices, zone, { settings.value(it) }, config.pluginsDir, scope,
        enabled = settings::enabled, sends = { settings.sends(it.name) }, role = role, logLine = log,
    )
    val rules = AlertRules(config.alerts)
    collector = HubCollector(config, MarstekVenusDriver(), repository, rules, integrations::publish, scope, log, mqtt, readings, role = role, recordsChanged = { devices?.refresh() }, callers = {
        val since = Instant.now().minus(CALLERS_RECENT)
        activity?.callers().orEmpty().filter { it.lastOf(*CloudActivity.KINDS.toTypedArray())?.isAfter(since) == true }.map { it.address }
    }).also { it.start() }
    integrations.start()
    // Values set in .env are copied in, so they keep working once their lines go.
    settings.adopt(integrations.fieldNames())
    incidentEvents.set { incident ->
        val device = runCatching { repository.devices().singleOrNull() }.getOrNull()
        // The summary's first findings as plain text (notifications show Markdown as it is); the whole
        // record is in the web page's Events.
        val message = incident.summary.lines().drop(2).take(5).filter { it.isNotBlank() }.joinToString("\n") { it.replace("**", "").trimStart('#', ' ') }
        runCatching { repository.insertEvent(device?.id, incident.at, "battery-incident", "warning", incident.title, message) }
            .onFailure { log("hub: storing the incident failed: $it") }
        integrations.publish(Alert(device?.id, device?.name ?: "Battery", AlertKind.BatteryFailure, Severity.Warning, incident.title, message, incident.at))
    }
    val auth = ApiAuth(config.apiToken, config.webPassword, dataDir.resolve("sessions.txt"), dataDir.resolve("web-password"))
    val version = System.getenv("VENUS_VERSION")?.takeIf { it.isNotBlank() } ?: "dev"
    val peer = config.peer?.let { second ->
        PeerLink(
            second.url, second.secret, repository, role, mqtt, dataDir, version, log, integrations::publish,
            keepsFile = { it == PeerLink.PASSWORD_FILE && auth.passwordLocked },
            fileTaken = { name ->
                when (name) {
                    PeerLink.PASSWORD_FILE -> auth.reloadPassword()
                    // Only what the change touches: Home Assistant would drop its connection for nothing.
                    PeerLink.SETTINGS_FILE -> settings.reload().let { changed ->
                        integrations.statuses().map { it.id }.filter { id -> id in changed || integrations.fields(id).orEmpty().any { it.name in changed } }
                            .forEach(integrations::restart)
                    }
                }
            },
        )
    }
    HubApi(
        repository, zone, auth, backups, mqtt, log, dataDir.resolve("incidents"), recent,
        devices = devices?.let { DeviceApi(it, zone, log, integrations.alerts) },
        server = ServerApi(
            version = version,
            zone = zone, life = life, repository = repository, dataDir = dataDir,
            cloud = activity, gateway = mqtt, devices = devices, integrations = integrations, rules = rules,
            setup = SetupCheck(activity, mqtt, repository::devices, role = role, peer = peer?.let { it::status }, shared = config.sharedAddress?.let { SharedAddress(it, config.sharedPort) }), logs = recent,
            // Raw logs exist only with the stand-in cloud.
            serverSettings = settings, rawLogs = activity != null,
            role = role, peer = peer?.let { it::status }, sharedAddress = config.sharedAddress,
        ),
        role = role,
        peer = peer,
        join = keyStore.parent?.let { PeerJoin(dataDir, it, log) },
    ).start(config.apiPort)
    peer?.start(scope)
    val access = when {
        config.apiToken != null && config.webPassword != null -> " (token or password required)"
        config.apiToken != null -> " (token required)"
        config.webPassword != null -> " (password required)"
        else -> ""
    }
    log("hub: API on port ${config.apiPort}$access")
}

/** The running stand-in cloud: what the batteries did last, and the link to them on the broker when one is configured. */
private class Cloud(val activity: CloudActivity, val gateway: MqttGateway?)

/** Answers the battery's cloud calls so it stays stable while its internet access is blocked. */
private fun startCloud(config: ServerConfig, settings: ServerSettings, backups: BackupStore, role: PairRole, onIncident: (IncidentRecorder.Incident) -> Unit): Cloud {
    val telemetry = TelemetryLog(config.dataDir) { settings.logKeepHours }
    runCatching { telemetry.replayActivity() }.onFailure { log("reading back the recent battery activity failed: $it") }
    val incidents = IncidentRecorder(config.dataDir.resolve("incidents"), ::log, onIncident, role = role)
    telemetry.observer = incidents::consume
    // The hub's own local-API traffic to the batteries goes into the same timeline as everything else.
    UdpTraffic.tap = { e -> telemetry.record("udp-${e.kind}", e.host, null, e.fields + ("port" to e.port.toString())) }
    // A rolling window: the oldest hour goes as a new one comes in.
    Executors.newSingleThreadScheduledExecutor { Thread(it, "log-prune").apply { isDaemon = true } }
        .scheduleWithFixedDelay({ runCatching { telemetry.prune() }.onFailure { log("pruning logs failed: $it") } }, 0, 10, TimeUnit.MINUTES)
    log("Venus Local server: stand-in cloud for Marstek batteries (zone ${config.zone}, local time ${config.timeLocal})")
    val captures = CaptureStore(config.dataDir.resolve("captured"))
    val upstream = config.upstreamIp?.let { UpstreamFetcher(it) }
    if (config.capture.isNotEmpty()) {
        log(
            if (upstream != null) "capture enabled for ${config.capture.joinToString { it.key }} via ${config.upstreamIp} (one request each, then local replay)"
            else "CAPTURE is set but UPSTREAM_IP is missing: nothing will be captured",
        )
    }

    CloudEndpoint("http ", ServerSocket(config.httpPort), telemetry, config.zone, config.timeLocal, config.answerTime, config.answerLegacyApi, captures, config.capture, upstream, backups, holdSeconds = config.holdSecondsHttp, console = ::log).start()
    CloudEndpoint(
        "https",
        LegacyTls.serverSocket(config.httpsPort, config.keyStore, config.keyStorePassword),
        telemetry, config.zone, config.timeLocal, config.answerTime, config.answerLegacyApi, captures, config.capture, upstream, backups, console = ::log,
    ).start()
    if (config.mqttPort > 0) MqttProbe(ServerSocket(config.mqttPort), telemetry, ::log).start()
    val broker = config.mqttBroker ?: return Cloud(telemetry.activity, null)
    lateinit var recorder: MqttRecorder
    val gateway = MqttGateway(
        publish = { topic, payload -> recorder.publish(topic, payload) },
        console = ::log,
        pollSeconds = config.mqttPollSeconds,
        topicsFile = config.dataDir.resolve("mqtt-batteries.txt"),
        pairs = config.mqttIds,
        event = { kind, fields -> telemetry.record(kind, "hub", null, fields) },
        role = role,
    )
    recorder = MqttRecorder(broker, telemetry, ::log, gateway::onMessage, messageLine = ::log)
    gateway.start()
    recorder.start()
    return Cloud(telemetry.activity, gateway)
}
