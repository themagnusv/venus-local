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
import dev.magnusv.venuslocal.server.hub.setup.SetupCheck
import dev.magnusv.venuslocal.server.hub.status.ServerLife
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Severity
import dev.magnusv.venuslocal.server.tls.LegacyTls
import dev.magnusv.venuslocal.transport.udp.UdpTraffic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

fun main() {
    val config = ServerConfig.fromEnvironment()
    // What the web page may change, with the .env rule.
    val settings = ServerSettings(config.dataDir.resolve("settings.json"), config.logKeepHours) { System.getenv(it) }
    // Shared: the cloud serves backups to the battery, the hub API keeps them in line with it.
    val backups = if (config.cloud) BackupStore(config.dataDir.resolve("backups")) else null
    // Incidents found in the cloud's log become hub events once the hub runs.
    val incidentEvents = AtomicReference<((IncidentRecorder.Incident) -> Unit)?>(null)
    val cloud = if (config.cloud) startCloud(config, settings, backups!!) { incident -> incidentEvents.get()?.invoke(incident) }
    else null.also { log("cloud stand-in: off (CLOUD=0)") }
    val mqtt = cloud?.gateway

    val hub = HubConfig.fromEnvironment()
    if (hub == null) log("hub: off (HUB=0)")
    else runCatching { startHub(hub, config.zone, backups, mqtt, cloud?.activity, config.dataDir, settings, incidentEvents, ::log) }
        .onFailure {
            // The stand-in's threads would keep a server without its hub running: exit, to be started again.
            log("hub: start failed: $it")
            exitProcess(1)
        }

    // Everything runs on background threads; keep the process alive.
    CountDownLatch(1).await()
}

/** History, statistics and alerts. Runs next to the cloud stand-in in the same process. */
private fun startHub(
    config: HubConfig,
    zone: ZoneId,
    backups: BackupStore?,
    mqtt: MqttGateway?,
    activity: CloudActivity?,
    dataDir: Path,
    settings: ServerSettings,
    incidentEvents: AtomicReference<((IncidentRecorder.Incident) -> Unit)?>,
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
        enabled = settings::enabled, sends = { settings.sends(it.name) }, logLine = log,
    )
    val rules = AlertRules(config.alerts)
    collector = HubCollector(config, MarstekVenusDriver(), repository, rules, integrations::publish, scope, log, mqtt, readings) {
        val since = Instant.now().minus(CALLERS_RECENT)
        activity?.callers().orEmpty().filter { it.lastOf(*CloudActivity.KINDS.toTypedArray())?.isAfter(since) == true }.map { it.address }
    }.also { it.start() }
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
    HubApi(
        repository, zone, ApiAuth(config.apiToken, config.webPassword, dataDir.resolve("sessions.txt"), dataDir.resolve("web-password")), backups, mqtt, log, dataDir.resolve("incidents"), recent,
        devices = devices?.let { DeviceApi(it, zone, log, integrations.alerts) },
        server = ServerApi(
            version = System.getenv("VENUS_VERSION")?.takeIf { it.isNotBlank() } ?: "dev",
            zone = zone, life = life, repository = repository, dataDir = dataDir,
            cloud = activity, gateway = mqtt, devices = devices, integrations = integrations, rules = rules,
            setup = SetupCheck(activity, mqtt, repository::devices), logs = recent,
            // Raw logs exist only with the stand-in cloud.
            serverSettings = settings, rawLogs = activity != null,
        ),
    ).start(config.apiPort)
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
private fun startCloud(config: ServerConfig, settings: ServerSettings, backups: BackupStore, onIncident: (IncidentRecorder.Incident) -> Unit): Cloud {
    val telemetry = TelemetryLog(config.dataDir) { settings.logKeepHours }
    runCatching { telemetry.replayActivity() }.onFailure { log("reading back the recent battery activity failed: $it") }
    val incidents = IncidentRecorder(config.dataDir.resolve("incidents"), ::log, onIncident)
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
    )
    recorder = MqttRecorder(broker, telemetry, ::log, gateway::onMessage, messageLine = ::log)
    gateway.start()
    recorder.start()
    return Cloud(telemetry.activity, gateway)
}
