package dev.magnusv.venuslocal.server.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * The server's settings the web page may change, kept in [file] (owner-only: it holds integration
 * secrets). One rule for each: a value set in `.env` ([env]) wins and is locked; it is also copied into
 * [file], so after the line is removed it keeps working and becomes editable.
 *
 * - [logKeepHours]: hours of raw logs (`LOG_KEEP_HOURS`), 1 to 90 days, 24 by default
 * - integration settings by their environment names ([value]), and which integrations are switched off
 * - the alert kinds not sent to integrations
 */
class ServerSettings(
    private val file: Path,
    envLogKeepHours: Long?,
    private val env: (String) -> String? = { null },
) {
    private data class Stored(
        val logKeepHours: Long? = null,
        val values: Map<String, String> = emptyMap(),
        val off: Set<String> = emptySet(),
        val alertsOff: Set<String> = emptySet(),
    )

    @Volatile private var stored: Stored = read()

    val logKeepLocked: Boolean = envLogKeepHours != null

    // The .env value is taken even when it can't be stored (it is in .env for this run anyway).
    init {
        if (envLogKeepHours != null && stored.logKeepHours != clamp(envLogKeepHours)) {
            val next = stored.copy(logKeepHours = clamp(envLogKeepHours))
            runCatching { save(next) }.onFailure { stored = next }
        }
    }

    /** Asked at each prune, so a change takes effect without a restart. */
    val logKeepHours: Long get() = stored.logKeepHours?.let(::clamp) ?: DEFAULT_LOG_KEEP_HOURS

    sealed interface Change {
        data object Ok : Change
        data object Locked : Change
        data object OutOfRange : Change
    }

    @Synchronized
    fun setLogKeepHours(hours: Long): Change = when {
        logKeepLocked -> Change.Locked
        hours !in MIN_LOG_KEEP_HOURS..MAX_LOG_KEEP_HOURS -> Change.OutOfRange
        else -> Change.Ok.also { save(stored.copy(logKeepHours = hours)) }
    }

    /** An integration setting: `.env` first, then what the page stored. */
    fun value(name: String): String? = envValue(name) ?: stored.values[name]

    fun locked(name: String): Boolean = envValue(name) != null

    /** Copies the `.env` values of [names] in, so they stay once their lines are removed (called at start). */
    @Synchronized
    fun adopt(names: Collection<String>) {
        val fromEnv = names.mapNotNull { name -> envValue(name)?.let { name to it } }.filter { (name, v) -> stored.values[name] != v }
        if (fromEnv.isNotEmpty()) runCatching { save(stored.copy(values = stored.values + fromEnv)) }
    }

    /**
     * Stores [values] (a blank one removes the setting); a [locked] name can't change. False when one
     * of them is locked (nothing is stored then).
     */
    @Synchronized
    fun setValues(values: Map<String, String>): Boolean {
        if (values.keys.any(::locked)) return false
        val next = stored.values.toMutableMap()
        values.forEach { (name, v) -> if (v.isBlank()) next.remove(name) else next[name] = v.trim() }
        save(stored.copy(values = next))
        return true
    }

    fun enabled(id: String): Boolean = id !in stored.off

    @Synchronized
    fun setEnabled(id: String, on: Boolean) = save(stored.copy(off = if (on) stored.off - id else stored.off + id))

    /** Whether alerts of [kind] (an `AlertKind` name) go to integrations. */
    fun sends(kind: String): Boolean = kind !in stored.alertsOff

    @Synchronized
    fun setSends(kinds: Map<String, Boolean>) =
        save(stored.copy(alertsOff = stored.alertsOff - kinds.filterValues { it }.keys + kinds.filterValues { !it }.keys))

    /** The other of two servers replaced the file: takes it as it is now. The names of the settings and integrations that differ. */
    @Synchronized
    fun reload(): Set<String> {
        val before = stored
        stored = read()
        return (before.values.keys + stored.values.keys).filter { before.values[it] != stored.values[it] && !locked(it) }.toSet() +
            (before.off - stored.off) + (stored.off - before.off)
    }

    private fun envValue(name: String) = env(name)?.takeIf { it.isNotEmpty() }

    private fun clamp(hours: Long) = hours.coerceIn(MIN_LOG_KEEP_HOURS, MAX_LOG_KEEP_HOURS)

    /** A file that is missing or unreadable means defaults; it is written again on the next change. */
    private fun read(): Stored = try {
        val obj = Json.parseToJsonElement(Files.readString(file)).jsonObject
        Stored(
            logKeepHours = obj["logKeepHours"]?.jsonPrimitive?.longOrNull,
            values = obj["values"]?.jsonObject?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty(),
            off = obj["off"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet().orEmpty(),
            alertsOff = obj["alertsOff"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }?.toSet().orEmpty(),
        )
    } catch (_: Exception) {
        Stored()
    }

    /** Written first, then taken: a value that couldn't be stored fails the change instead of vanishing at the next start. */
    private fun save(next: Stored) {
        Files.createDirectories(file.parent)
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        try {
            val obj = JsonObject(
                listOfNotNull(
                    next.logKeepHours?.let { "logKeepHours" to JsonPrimitive(it) },
                    next.values.takeIf { it.isNotEmpty() }?.let { v -> "values" to JsonObject(v.mapValues { JsonPrimitive(it.value) }) },
                    next.off.takeIf { it.isNotEmpty() }?.let { "off" to JsonArray(it.sorted().map(::JsonPrimitive)) },
                    next.alertsOff.takeIf { it.isNotEmpty() }?.let { "alertsOff" to JsonArray(it.sorted().map(::JsonPrimitive)) },
                ).toMap(),
            )
            Files.deleteIfExists(tmp)
            // Owner-only from the start: never readable by others, not even for a moment.
            if (tmp.fileSystem.supportedFileAttributeViews().contains("posix")) {
                Files.createFile(tmp, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            }
            Files.writeString(tmp, "$obj\n")
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(tmp) }
            throw e
        }
        stored = next
    }

    companion object {
        const val DEFAULT_LOG_KEEP_HOURS = 24L
        const val MIN_LOG_KEEP_HOURS = 1L
        const val MAX_LOG_KEEP_HOURS = 24L * 90
    }
}
