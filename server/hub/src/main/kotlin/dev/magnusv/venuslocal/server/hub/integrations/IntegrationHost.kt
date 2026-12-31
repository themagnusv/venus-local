package dev.magnusv.venuslocal.server.hub.integrations

import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.devices.DeviceHost
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Battery
import dev.magnusv.venuslocal.server.integration.Field
import dev.magnusv.venuslocal.server.integration.Hub
import dev.magnusv.venuslocal.server.integration.Integration
import dev.magnusv.venuslocal.server.integration.IntegrationFactory
import dev.magnusv.venuslocal.server.integration.Settings
import dev.magnusv.venuslocal.server.integration.TestResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.util.ServiceLoader
import java.util.concurrent.ConcurrentHashMap

/**
 * Runs the integrations: the ones built into the server and any plugin JARs in [pluginsDir]. Each one
 * that is configured and [enabled] gets the [Hub] view of the batteries and the alerts (the kinds
 * [sends] lets through); a failing one is logged and left out, never taking the hub down. One can be
 * started again with its current settings ([restart]) and tested ([test]).
 */
class IntegrationHost(
    devices: DeviceHost?,
    override val zone: ZoneId,
    private val settings: Settings,
    private val pluginsDir: Path?,
    private val scope: CoroutineScope,
    /** Switched on in the web page (all are, until switched off). */
    private val enabled: (id: String) -> Boolean = { true },
    /** Alert kinds sent to integrations; the others are still recorded. */
    private val sends: (AlertKind) -> Boolean = { true },
    /** With a second server: whether the batteries are here. */
    private val role: PairRole = PairRole(),
    /** They have to be here for this long first, so a restart doesn't pass Home Assistant back and forth. */
    private val settleMillis: Long = 20_000,
    private val logLine: (String) -> Unit,
) : Hub {
    private val _alerts = MutableSharedFlow<Alert>(extraBufferCapacity = 64)
    override val alerts: SharedFlow<Alert> = _alerts.asSharedFlow()

    override val batteries: StateFlow<Map<String, Battery>> = devices?.devices
        ?.map { hosted -> hosted.mapValues { (_, h) -> HostedBattery(h) } }
        ?.stateIn(scope, SharingStarted.Eagerly, emptyMap())
        ?: MutableStateFlow(emptyMap())

    override fun log(line: String) = logLine(line)

    /** For the hub: hands an alert to every integration, unless its kind is switched off. */
    fun publish(alert: Alert) {
        if (sends(alert.kind)) _alerts.tryEmit(alert)
    }

    /** How an integration is doing; [configured] false when its settings are missing; [enabled] false when switched off. */
    data class Status(val id: String, val configured: Boolean, val ok: Boolean?, val text: String, val since: Instant, val enabled: Boolean = true)

    private val statuses = ConcurrentHashMap<String, Status>()
    @Volatile private var factories: List<IntegrationFactory> = emptyList()
    /** What runs, by id: the integration (for its test) and its job (to stop it). */
    private val running = ConcurrentHashMap<String, Pair<Integration, Job>>()

    /** Every integration found, built in or plugin, by id. */
    fun statuses(): List<Status> = statuses.values.sortedBy { it.id }

    /** Every setting any integration reads, by name. */
    fun fieldNames(): Set<String> = factories.flatMap { f -> f.fields.map { it.name } }.toSet()

    /** The settings an integration reads; null for an id that isn't there. */
    fun fields(id: String): List<Field>? = factories.firstOrNull { it.id == id }?.fields

    fun start() {
        factories = factories()
        if (role.paired) followRole()
        val started = factories.mapNotNull { factory -> factory.id.takeIf { startOne(factory) } }
        log("integrations: ${started.joinToString().ifEmpty { "none configured" }}")
    }

    /** Whether integrations that need the batteries run here now. */
    @Volatile private var batteriesHere = !role.paired

    private fun followRole() = scope.launch {
        var since: Long? = null
        while (isActive) {
            val now = System.nanoTime() / 1_000_000
            since = if (role.active) since ?: now else null
            val here = since?.let { now - it >= settleMillis } == true
            if (here != batteriesHere) {
                batteriesHere = here
                factories.filter { it.needsBatteries }.forEach { runCatching { restart(it.id) } }
            }
            delay(minOf(1_000, settleMillis))
        }
    }

    /** Stops [id] and starts it again with the settings as they are now (after the web page changed them); false for an unknown id. */
    @Synchronized
    fun restart(id: String): Boolean {
        val factory = factories.firstOrNull { it.id == id } ?: return false
        running.remove(id)?.second?.cancel()
        if (startOne(factory)) log("integrations: $id started again")
        return true
    }

    /**
     * Whether [id] would start with [candidate] settings (before they are stored); the failure names
     * only its kind, since the values may hold secrets. Null for an unknown id.
     */
    fun check(id: String, candidate: Settings): Result<Unit>? {
        val factory = factories.firstOrNull { it.id == id } ?: return null
        return runCatching { factory.create(candidate) }.map { }.recoverCatching { throw IllegalArgumentException(it::class.simpleName) }
    }

    /** "Save and test": what the running integration says; null for an unknown id. */
    suspend fun test(id: String): TestResult? {
        if (factories.none { it.id == id }) return null
        val integration = running[id]?.first ?: return TestResult(false, statuses[id]?.text ?: "Not running")
        return runCatching { integration.test() }.getOrElse { TestResult(false, "The test failed: ${it.message}") }
    }

    /** True when it runs. */
    private fun startOne(factory: IntegrationFactory): Boolean {
        val id = factory.id
        val on = enabled(id)
        fun set(configured: Boolean, ok: Boolean?, text: String) {
            statuses[id] = Status(id, configured, ok, text, Instant.now(), on)
        }
        val job = SupervisorJob(scope.coroutineContext[Job])
        return runCatching {
            val integration = factory.create(settings)
            when {
                integration == null -> set(false, null, "Not configured").let { job.cancel(); false }
                !on -> set(true, null, "Switched off").let { job.cancel(); false }
                factory.needsBatteries && !batteriesHere -> set(true, null, "Runs on the other server").let { job.cancel(); false }
                else -> {
                    set(true, true, "Started")
                    running[id] = integration to job
                    // A stopped one may still report (a send in flight): only the running one's reports count.
                    integration.start(Scoped { ok, text -> if (running[id]?.second === job) set(true, ok, text) }, CoroutineScope(scope.coroutineContext + job))
                    true
                }
            }
        }.getOrElse {
            // The kind of failure only: its message may quote a setting, and settings hold secrets.
            set(true, false, "Failed to start (${it::class.simpleName})")
            log("integrations: $id failed to start (${it::class.simpleName})")
            running.remove(id, running[id]?.takeIf { r -> r.second === job })
            job.cancel()
            false
        }
    }

    /** The hub as one integration sees it: its reports are filed under its own name. */
    private inner class Scoped(private val onReport: (Boolean, String) -> Unit) : Hub by this@IntegrationHost {
        override fun report(ok: Boolean, text: String) = onReport(ok, text)
    }

    private fun factories(): List<IntegrationFactory> {
        val jars = pluginsDir?.takeIf(Files::isDirectory)?.let { dir ->
            Files.list(dir).use { files -> files.filter { it.toString().endsWith(".jar") }.toList() }
        }.orEmpty()
        if (jars.isNotEmpty()) log("integrations: plugins ${jars.joinToString { it.fileName.toString() }}")
        val loader = if (jars.isEmpty()) javaClass.classLoader
        else URLClassLoader(jars.map { it.toUri().toURL() }.toTypedArray(), javaClass.classLoader)
        return ServiceLoader.load(IntegrationFactory::class.java, loader).stream().toList().mapNotNull { provider ->
            runCatching { provider.get() }.onFailure { log("integrations: can't load ${provider.type().name}: $it") }.getOrNull()
        }.sortedBy { it.id }
    }

    private class HostedBattery(private val hosted: DeviceHost.Hosted) : Battery {
        override val id get() = hosted.device.identity.id
        override val name get() = hosted.record.value.name
        override val model get() = hosted.record.value.model
        override val firmware get() = hosted.record.value.firmware?.toString()
        override val device get() = hosted.device
        override suspend fun apply(change: Change): Result<Unit> = hosted.changes.submit(change).await()
    }
}
