package dev.magnusv.venuslocal.core.hubapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate

/** Statistics views, matching the hub's `period` parameter. */
enum class StatsPeriod { Day, Month, Year, Total }

/** The hub answered with an error, or couldn't be reached at all ([status] null). */
class HubException(message: String, val status: Int? = null, cause: Throwable? = null) : IOException(message, cause)

/**
 * Client for the home hub API. Plain HttpURLConnection, so it runs on Android and the JVM alike.
 * [address] may omit the scheme ("192.168.0.132:8080") and defaults to http.
 */
class HubClient(address: String, private val token: String? = null) {
    val baseUrl: String = normalize(address)

    suspend fun health(): HealthDto = get("/api/v1/health", HealthDto.serializer())

    /** The server itself, and the second one when there are two. */
    suspend fun server(): ServerInfoDto = get("/api/v2/server", ServerInfoDto.serializer())

    suspend fun devices(): List<DeviceDto> = get("/api/v1/devices", ListSerializer(DeviceDto.serializer()))

    suspend fun energy(deviceId: String, period: StatsPeriod, date: LocalDate): EnergyDto =
        get("/api/v1/devices/${enc(deviceId)}/energy?period=${period.name.lowercase()}&date=$date", EnergyDto.serializer())

    suspend fun samples(deviceId: String, from: Instant, to: Instant, points: Int = 300): List<SamplePointDto> =
        get("/api/v1/devices/${enc(deviceId)}/samples?from=$from&to=$to&points=$points", ListSerializer(SamplePointDto.serializer()))

    suspend fun events(deviceId: String? = null, limit: Int = 50): List<EventDto> =
        get("/api/v1/events?limit=$limit" + (deviceId?.let { "&device=${enc(it)}" } ?: ""), ListSerializer(EventDto.serializer()))

    /** Battery failures the hub noticed, newest first. */
    suspend fun incidents(): List<IncidentDto> = get("/api/v1/incidents", ListSerializer(IncidentDto.serializer()))

    /** The latest BMS reading the hub holds, or null when it has none. */
    suspend fun bmsLatest(deviceId: String): BmsDto? =
        try {
            get("/api/v1/devices/${enc(deviceId)}/bms/latest", BmsDto.serializer())
        } catch (e: HubException) {
            if (e.status == 404) null else throw e
        }

    suspend fun bms(deviceId: String, from: Instant, to: Instant, points: Int = 300): List<BmsDto> =
        get("/api/v1/devices/${enc(deviceId)}/bms?from=$from&to=$to&points=$points", ListSerializer(BmsDto.serializer()))

    /** The hub's log lines after [after] (0: the newest [limit] lines). */
    suspend fun log(after: Long, limit: Int = 300): LogPageDto =
        get("/api/v1/log?after=$after&limit=$limit", LogPageDto.serializer())

    /** Brings the battery's stored configuration backup in line with [fields]; see [BackupUpdateDto]. */
    suspend fun updateBackup(devid: String, fields: Map<String, String>): BackupUpdateResultDto =
        request("POST", "/api/v1/backups/${enc(devid)}", BackupUpdateResultDto.serializer(), json.encodeToString(BackupUpdateDto.serializer(), BackupUpdateDto(fields)))

    /** The battery's last MQTT status held by the hub, or null when the hub has none for this device. */
    suspend fun mqttStatus(deviceKey: String): MqttStatusDto? =
        try {
            get("/api/v1/devices/${enc(deviceKey)}/mqtt", MqttStatusDto.serializer())
        } catch (e: HubException) {
            if (e.status == 404) null else throw e
        }

    /** Sends one request to the battery through the hub's broker; the hub queues it behind others. */
    suspend fun mqttCommand(deviceKey: String, payload: String): MqttReplyDto =
        request(
            "POST", "/api/v1/devices/${enc(deviceKey)}/mqtt", MqttReplyDto.serializer(),
            json.encodeToString(MqttCommandDto.serializer(), MqttCommandDto(payload)), readTimeoutMs = COMMAND_TIMEOUT_MS,
        )

    // API v2: changes the hub applies with its own copy of the battery, one at a time, and answers with the outcome.

    suspend fun setSetting(deviceId: String, setting: String, value: JsonPrimitive): ChangeResultDto =
        change("PUT", "/api/v2/devices/${enc(deviceId)}/settings/${enc(setting)}", json.encodeToString(SettingValueDto.serializer(), SettingValueDto(value)))

    suspend fun setMode(deviceId: String, mode: String): ChangeResultDto =
        change("PUT", "/api/v2/devices/${enc(deviceId)}/mode", json.encodeToString(ModeDto.serializer(), ModeDto(mode)))

    suspend fun saveRule(deviceId: String, rule: RuleDto): ChangeResultDto =
        change("PUT", "/api/v2/devices/${enc(deviceId)}/schedule/rules/${rule.slot}", json.encodeToString(RuleDto.serializer(), rule))

    suspend fun deleteRule(deviceId: String, slot: Int): ChangeResultDto =
        change("DELETE", "/api/v2/devices/${enc(deviceId)}/schedule/rules/$slot", null)

    suspend fun syncClock(deviceId: String): ChangeResultDto =
        change("POST", "/api/v2/devices/${enc(deviceId)}/clock/sync", null)

    /** Renames a battery in the hub's records, so every phone, the web page and Home Assistant use the name. */
    suspend fun rename(deviceId: String, name: String): DeviceInfoDto =
        request("PUT", "/api/v2/devices/${enc(deviceId)}/name", DeviceInfoDto.serializer(), json.encodeToString(NameDto.serializer(), NameDto(name)))

    private suspend fun change(method: String, path: String, body: String?): ChangeResultDto =
        request(method, path, ChangeResultDto.serializer(), body, readTimeoutMs = CHANGE_TIMEOUT_MS)

    private suspend fun <T> get(path: String, serializer: DeserializationStrategy<T>): T = request("GET", path, serializer)

    private suspend fun <T> request(
        method: String, path: String, serializer: DeserializationStrategy<T>, body: String? = null, readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): T = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        fun report(outcome: String) = HubTraffic.tap?.let { tap ->
            runCatching { tap(HubTraffic.Call(method, path, body, outcome, (System.nanoTime() - started) / 1_000_000)) }
        }
        try {
            exchange(method, path, serializer, body, readTimeoutMs).also { report("ok") }
        } catch (e: HubException) {
            report(e.status?.let { "HTTP $it: ${e.message}" } ?: e.message.orEmpty())
            throw e
        }
    }

    private fun <T> exchange(
        method: String, path: String, serializer: DeserializationStrategy<T>, body: String?, readTimeoutMs: Int,
    ): T {
        val connection = try {
            URI.create(baseUrl + path).toURL().openConnection() as HttpURLConnection
        } catch (e: IllegalArgumentException) {
            throw HubException("Invalid address: $baseUrl", cause = e)
        }
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = readTimeoutMs
            connection.requestMethod = method
            connection.setRequestProperty("Accept", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                try {
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                } catch (e: IOException) {
                    throw HubException("Can't reach $baseUrl: ${e.message}", cause = e)
                }
            }
            val status = try {
                connection.responseCode
            } catch (e: IOException) {
                throw HubException("Can't reach $baseUrl: ${e.message}", cause = e)
            }
            if (status !in 200..299) {
                val body = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val reason = runCatching { json.decodeFromString(ErrorDto.serializer(), body).error }.getOrNull()
                throw HubException(reason ?: "HTTP $status", status)
            }
            return json.decodeFromString(serializer, connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
        const val READ_TIMEOUT_MS = 15_000
        /** The hub may wait for a poll in flight, the answer and a status read after it. */
        const val COMMAND_TIMEOUT_MS = 45_000
        /** The hub waits up to 60 s for a change's outcome before answering 202. */
        const val CHANGE_TIMEOUT_MS = 70_000
        val json = Json { ignoreUnknownKeys = true }

        fun enc(s: String): String = URLEncoder.encode(s, Charsets.UTF_8)

        fun normalize(address: String): String {
            val trimmed = address.trim().trimEnd('/')
            return if ("://" in trimmed) trimmed else "http://$trimmed"
        }
    }
}
