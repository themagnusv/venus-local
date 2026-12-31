package dev.magnusv.venuslocal.server.integration

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.change.Change
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/**
 * Connects the hub to another system: Home Assistant, a notification service, a home automation bus.
 *
 * To write one: implement [IntegrationFactory], list it in
 * `META-INF/services/dev.magnusv.venuslocal.server.integration.IntegrationFactory`, and either build it
 * into the server or drop its JAR into the plugins directory (`PLUGINS_DIR`, `/plugins` in the image).
 * An integration only sees what [Hub] offers; batteries are read and changed through the same device
 * model and change queue as the app's, so it needs no battery protocol knowledge.
 */
interface IntegrationFactory {
    /** Short and stable, e.g. `ntfy`, `homeassistant`; used in the log. */
    val id: String

    /**
     * The settings it reads, so the web page can show and change them (a value in `.env` wins and is
     * locked there). None: the page shows only how it is doing.
     */
    val fields: List<Field> get() = emptyList()

    /**
     * It shows or changes the batteries' state, so with two servers it runs only on the one the
     * batteries are on. One that only passes alerts on runs on both: each server sends its own.
     */
    val needsBatteries: Boolean get() = false

    /** The integration, or null when it isn't configured (its settings are missing). */
    fun create(settings: Settings): Integration?
}

/**
 * One setting by its environment name, e.g. `NTFY_TOKEN`; a [secret] is never shown again once set;
 * [default] is what applies while it is empty (the page shows it as a hint).
 */
data class Field(val name: String, val secret: Boolean = false, val required: Boolean = false, val default: String? = null)

/**
 * A running integration; started once, stopped when [scope] is cancelled (at shutdown, or when the
 * web page changes its settings and it starts again).
 */
fun interface Integration {
    fun start(hub: Hub, scope: CoroutineScope)

    /** "Save and test" in the web page: a test message, or whether it is connected. */
    suspend fun test(): TestResult = TestResult(false, "No test for this integration")
}

/** How a test went, in the integration's own words. */
data class TestResult(val ok: Boolean, val text: String)

/** The server's settings (environment variables, or what the web page stored), e.g. `settings["NTFY_URL"]`. */
fun interface Settings {
    operator fun get(name: String): String?
}

/** What an integration sees of the hub. */
interface Hub {
    /**
     * Batteries that can be read and changed, by id. Grows as the hub records new ones; empty while
     * the MQTT broker isn't set up (only batteries on the broker can be controlled).
     */
    val batteries: StateFlow<Map<String, Battery>>

    /** Everything the hub raises: low battery, offline, back online, battery restarts. */
    val alerts: SharedFlow<Alert>

    /** The server's IANA time zone, e.g. `Europe/Kyiv`. */
    val zone: java.time.ZoneId

    fun log(line: String)

    /**
     * How this integration is doing, for the server page: e.g. `report(true, "Connected to
     * tcp://ha:1883, 23 entities")` or `report(false, "Can't reach ntfy.sh")`. The newest report counts.
     */
    fun report(ok: Boolean, text: String) {}
}

/** A battery as integrations see it. */
interface Battery {
    val id: String
    val name: String
    /** E.g. `Venus E 3.0`. */
    val model: String
    val firmware: String?

    /** Status, capabilities and settings, as the driver describes them. */
    val device: Device

    /** Queues [change] behind every other change for this battery and returns its outcome. */
    suspend fun apply(change: Change): Result<Unit>
}

enum class Severity { Info, Warning }

enum class AlertKind {
    LowBattery,
    BatteryRecovered,
    Offline,
    BackOnline,

    /** The battery restarted or fell silent; the server keeps the hour of log before it (incidents). */
    BatteryFailure,

    /** The battery started running the backup socket off-grid: the grid went down. */
    GridLost,

    /** The battery needs the grid again (charging, passing through, feeding the house): the grid is back. */
    GridBack,

    /** A protection flag the battery doesn't show in normal running (`ei`, `eb`), e.g. its output cut for an overload. */
    ProtectionTrip,

    /** The protection flags are back to normal running. */
    ProtectionCleared,

    /** A change between normal values of the protection flags (on grid, off-grid): kept, not sent. */
    ProtectionFlags,

    /** With two servers: the other one hasn't been reached for a few minutes. */
    OtherServerDown,

    /** The other server is reached again. */
    OtherServerBack,
}

data class Alert(
    /** Null when the server can't tell which battery it was. */
    val deviceId: String?,
    val deviceName: String,
    val kind: AlertKind,
    val severity: Severity,
    val title: String,
    val message: String,
    val at: Instant,
    /** The values in [title] and [message] (`name`, `soc`, `minutes`), for a page that writes the text in its own language. */
    val params: Map<String, String> = emptyMap(),
)
