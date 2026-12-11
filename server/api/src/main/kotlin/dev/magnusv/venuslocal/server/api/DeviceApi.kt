package dev.magnusv.venuslocal.server.api

import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.ChangeSupersededException
import dev.magnusv.venuslocal.core.device.change.DeviceChanges
import dev.magnusv.venuslocal.core.device.change.pendingValue
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingRejectedException
import dev.magnusv.venuslocal.core.hubapi.ChangeResultDto
import dev.magnusv.venuslocal.core.hubapi.DeviceEventDto
import dev.magnusv.venuslocal.core.hubapi.ErrorDto
import dev.magnusv.venuslocal.core.hubapi.ModeDto
import dev.magnusv.venuslocal.core.hubapi.NameDto
import dev.magnusv.venuslocal.core.hubapi.RuleDto
import dev.magnusv.venuslocal.core.hubapi.SettingValueDto
import dev.magnusv.venuslocal.core.hubapi.toRule
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.server.hub.devices.DeviceHost
import io.ktor.http.HttpStatusCode
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.sse.heartbeat
import io.ktor.server.sse.sse
import io.ktor.sse.ServerSentEvent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import dev.magnusv.venuslocal.server.integration.Alert
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * API v2: the batteries as their driver describes them, and changes to them. Every change goes
 * through the battery's change queue, one at a time, like the app's; a request waits for the outcome
 * for up to [CHANGE_WAIT_MILLIS], after which the change carries on and its outcome arrives as a
 * `change` event.
 *
 * - `GET /api/v2/devices`, `GET /api/v2/devices/{id}`, `GET /api/v2/devices/{id}/details`
 * - `PUT /api/v2/devices/{id}/name` `{"name": "Garage"}`
 * - `GET /api/v2/devices/{id}/settings`, `PUT /api/v2/devices/{id}/settings/{setting}` `{"value": ...}`
 * - `PUT /api/v2/devices/{id}/mode` `{"mode": "Manual"}`
 * - `GET /api/v2/devices/{id}/schedule`, `PUT|DELETE /api/v2/devices/{id}/schedule/rules/{slot}`
 * - `POST /api/v2/devices/{id}/clock/sync`: sets the battery's clock to the server's
 * - `GET /api/v2/events`: Server-Sent Events, see [DeviceEventDto]; current values first, then changes
 *
 * The full description is `docs/api-v2.yaml` (OpenAPI).
 */
class DeviceApi(
    private val host: DeviceHost,
    private val zone: ZoneId,
    private val log: (String) -> Unit = {},
    /** What the hub raises (low battery, offline, battery failure); sent as `alert` events. */
    private val alerts: Flow<Alert> = emptyFlow(),
    /** How often the event stream says `ping`, so a client can tell a dead connection from a quiet battery. */
    private val heartbeat: Duration = 20.seconds,
) {
    fun Route.deviceRoutes() {
        route("/api/v2") {
            get("/devices") { call.respond(host.devices.value.values.map { it.toInfo() }) }

            get("/devices/{id}") { call.respond(call.hosted().toInfo()) }

            get("/devices/{id}/details") { call.respond(call.hosted().toDetails()) }

            delete("/devices/{id}") {
                val hosted = call.hosted()
                if (!host.forget(hosted.device.identity.id)) throw NotFoundException("The hub has no record of this battery")
                call.respond(HttpStatusCode.NoContent)
            }

            put("/devices/{id}/name") {
                val hosted = call.hosted()
                val name = call.receive<NameDto>().name.trim()
                require(name.isNotEmpty() && name.length <= 60) { "name: 1 to 60 characters" }
                if (!host.rename(hosted.device.identity.id, name)) throw NotFoundException("The hub has no record of this battery")
                call.respond(hosted.toInfo())
            }

            get("/devices/{id}/settings") {
                val hosted = call.hosted()
                val inFlight = hosted.changes.inFlight.value
                call.respond(hosted.device.capabilities.value.settings.map { it.toDto(inFlight.pendingValue(it.id)) })
            }

            put("/devices/{id}/settings/{setting}") {
                val hosted = call.hosted()
                val id = SettingId(call.parameters["setting"]!!)
                val setting = hosted.device.capabilities.value.setting(id) ?: throw NotFoundException("This battery has no setting $id")
                call.apply(hosted, changeFor(setting, call.receive<SettingValueDto>().value))
            }

            put("/devices/{id}/mode") {
                val hosted = call.hosted()
                val name = call.receive<ModeDto>().mode
                val mode = WorkMode.entries.firstOrNull { it.name.equals(name, ignoreCase = true) && it != WorkMode.Passive }
                    ?: throw IllegalArgumentException("mode: one of ${WorkMode.entries.filter { it != WorkMode.Passive }.joinToString()}")
                call.apply(hosted, Change.SelectMode(mode))
            }

            get("/devices/{id}/schedule") {
                val schedule = call.hosted().schedule()
                // Until the battery's first status (it carries every slot) the rules are unknown, not none.
                val rules = schedule.rules.value
                    ?: return@get call.respond(HttpStatusCode.ServiceUnavailable, ErrorDto("The battery's rules haven't arrived yet"))
                call.respond(scheduleDto(rules, schedule.limits.value))
            }

            put("/devices/{id}/schedule/rules/{slot}") {
                val hosted = call.hosted()
                hosted.schedule()
                val slot = call.parameters["slot"]!!.toIntOrNull() ?: throw IllegalArgumentException("slot: a number expected")
                call.apply(hosted, Change.SaveRule(call.receive<RuleDto>().toRule(slot)))
            }

            delete("/devices/{id}/schedule/rules/{slot}") {
                val hosted = call.hosted()
                hosted.schedule()
                val slot = call.parameters["slot"]!!.toIntOrNull() ?: throw IllegalArgumentException("slot: a number expected")
                call.apply(hosted, Change.DeleteRule(slot))
            }

            post("/devices/{id}/clock/sync") {
                call.apply(call.hosted(), Change.SetClock(LocalDateTime.now(zone)))
            }

            sse("/events") {
                heartbeat {
                    period = this@DeviceApi.heartbeat
                    event = ServerSentEvent(data = "{}", event = "ping")
                }
                events().collect { event -> send(json.encodeToString(DeviceEventDto.serializer(), event), event = event.type) }
            }
        }
    }

    private fun RoutingCall.hosted(): DeviceHost.Hosted =
        host.devices.value[parameters["id"]!!] ?: throw NotFoundException("No battery with this id is controlled through the hub")

    private fun DeviceHost.Hosted.schedule(): ScheduleControl =
        device.capabilities.value.get<ScheduleControl>() ?: throw NotFoundException("This battery has no schedule")

    /** Queues [change], waits for its outcome and answers with it. */
    private suspend fun RoutingCall.apply(hosted: DeviceHost.Hosted, change: Change) {
        log("hub: API change for ${hosted.record.value.name}: $change")
        val outcome = withTimeoutOrNull(CHANGE_WAIT_MILLIS) { hosted.changes.submit(change).await() }
        val error = outcome?.exceptionOrNull()
        when {
            outcome == null -> respond(HttpStatusCode.Accepted, ChangeResultDto(false, "Still being applied; the outcome follows as a change event"))
            error == null -> respond(ChangeResultDto(true))
            else -> respond(statusOf(error), ChangeResultDto(false, error.message ?: error::class.simpleName))
        }
    }

    private fun statusOf(error: Throwable) = when (error) {
        is SettingRejectedException, is ChangeSupersededException -> HttpStatusCode.Conflict
        is IllegalArgumentException -> HttpStatusCode.BadRequest
        is UnsupportedOperationException -> HttpStatusCode.UnprocessableEntity
        // The battery didn't answer, or the link to it is down.
        else -> HttpStatusCode.BadGateway
    }

    /** Every battery's events; each starts with its current values. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun events(): Flow<DeviceEventDto> = merge(
        host.devices.flatMapLatest { devices -> devices.values.map(::eventsOf).merge() },
        alerts.map { DeviceEventDto("alert", it.deviceId, it.at.toString(), alert = it.toDto()) },
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun eventsOf(hosted: DeviceHost.Hosted): Flow<DeviceEventDto> {
        val device = hosted.device
        val id = device.identity.id
        fun now() = Instant.now().toString()
        val status = hosted.reading.filterNotNull().distinctUntilChangedBy { it.status.timestamp }
            .map { DeviceEventDto("status", id, it.status.timestamp.toString(), status = it.toDto()) }
        val online = device.online.map { DeviceEventDto("online", id, now(), online = it) }
        val mode = device.status.mapNotNull { it?.workMode }.distinctUntilChanged()
            .map { DeviceEventDto("mode", id, now(), mode = it.name) }
        val settings = device.capabilities.flatMapLatest { caps ->
            caps.settings.map { setting -> setting.value.map { DeviceEventDto("setting", id, now(), setting = setting.toDto(null)) } }.merge()
        }
        val changes = hosted.changes.events.filterIsInstance<DeviceChanges.Event.Finished>().map { finished ->
            val error = finished.result.exceptionOrNull()
            DeviceEventDto("change", id, now(), subject = finished.change.subject.label(), ok = error == null, error = error?.message)
        }
        return merge(status, online, mode, settings, changes)
    }

    companion object {
        /** Long enough for a mode change that first switches UPS off: two writes through the gateway's queue. */
        const val CHANGE_WAIT_MILLIS = 60_000L

        private val json = Json { encodeDefaults = true; explicitNulls = false }

        fun notFound(e: NotFoundException) = ErrorDto(e.message ?: "not found")
    }
}
