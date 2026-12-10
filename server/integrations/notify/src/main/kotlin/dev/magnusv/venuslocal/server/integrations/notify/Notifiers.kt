package dev.magnusv.venuslocal.server.integrations.notify

import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Field
import dev.magnusv.venuslocal.server.integration.Hub
import dev.magnusv.venuslocal.server.integration.Integration
import dev.magnusv.venuslocal.server.integration.IntegrationFactory
import dev.magnusv.venuslocal.server.integration.Settings
import dev.magnusv.venuslocal.server.integration.Severity
import dev.magnusv.venuslocal.server.integration.TestResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

/** Push notification through ntfy (https://ntfy.sh or self-hosted). `NTFY_URL` includes the topic; `NTFY_TOKEN` is optional. */
class NtfyFactory : IntegrationFactory {
    override val id = "ntfy"
    override val fields = listOf(Field("NTFY_URL", secret = true, required = true), Field("NTFY_TOKEN", secret = true))

    override fun create(settings: Settings): Integration? {
        val topicUrl = settings["NTFY_URL"]?.takeIf { it.isNotBlank() } ?: return null
        val token = settings["NTFY_TOKEN"]?.takeIf { it.isNotBlank() }
        return sendingAlerts(id, URI.create(topicUrl).host) { alert ->
            HttpRequest.newBuilder(URI.create(topicUrl))
                .header("Title", alert.title)
                .header("Priority", if (alert.severity == Severity.Warning) "high" else "default")
                .header("Tags", if (alert.severity == Severity.Warning) "warning,battery" else "battery")
                .apply { if (token != null) header("Authorization", "Bearer $token") }
                .POST(HttpRequest.BodyPublishers.ofString(alert.message))
        }
    }
}

/**
 * Posts each alert as JSON to a Home Assistant webhook (`HA_WEBHOOK_URL`). An automation with a
 * webhook trigger turns it into a notification (see server/README.md).
 */
class HomeAssistantWebhookFactory : IntegrationFactory {
    override val id = "homeassistant-webhook"
    override val fields = listOf(Field("HA_WEBHOOK_URL", secret = true, required = true))

    override fun create(settings: Settings): Integration? {
        val webhookUrl = settings["HA_WEBHOOK_URL"]?.takeIf { it.isNotBlank() } ?: return null
        return sendingAlerts(id, URI.create(webhookUrl).host) { alert ->
            val body = buildJsonObject {
                put("device_id", alert.deviceId)
                put("device", alert.deviceName)
                put("kind", alert.kind.name)
                put("severity", alert.severity.name.lowercase())
                put("title", alert.title)
                put("message", alert.message)
                put("time", alert.at.toString())
            }
            HttpRequest.newBuilder(URI.create(webhookUrl))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
        }
    }
}

/**
 * Sends every alert with the request [build] makes; a failure is logged and the next alert goes out as
 * usual. Reports to the server page where alerts go and how the last one went; [host] only, since the
 * full address often holds a secret. Its test sends a made-up alert the same way.
 */
internal fun sendingAlerts(id: String, host: String?, build: (Alert) -> HttpRequest.Builder) = object : Integration {
    override fun start(hub: Hub, scope: CoroutineScope) {
        hub.report(true, "Sends alerts to $host")
        scope.launch {
            hub.alerts.collect { alert ->
                scope.launch(Dispatchers.IO) {
                    runCatching { send(build(alert)) }
                        .onSuccess { hub.report(true, "Sends alerts to $host; the last one went out at ${alert.at}") }
                        .onFailure {
                            hub.log("$id: sending an alert failed: $it")
                            hub.report(false, "The last alert couldn't be sent to $host: ${reason(it)}")
                        }
                }
            }
        }
    }

    override suspend fun test(): TestResult = withContext(Dispatchers.IO) {
        val alert = Alert(null, "Venus Local", AlertKind.BackOnline, Severity.Info, "Test from Venus Local", "If you see this, alerts reach you.", Instant.now())
        runCatching { send(build(alert)) }.fold(
            { TestResult(true, "Sent to $host") },
            { TestResult(false, "Couldn't send to $host: ${reason(it)}") },
        )
    }
}

/**
 * Refused: the status and the service's own short answer, which names the usual setup mistakes
 * (Telegram's "chat not found", Pushover's "user key is invalid"); none of them repeats a token.
 */
private fun send(request: HttpRequest.Builder) {
    val response = http.send(request.timeout(Duration.ofSeconds(15)).build(), HttpResponse.BodyHandlers.ofString())
    check(response.statusCode() in 200..299) {
        val answer = response.body().orEmpty().replace(Regex("\\s+"), " ").trim().take(200)
        "HTTP ${response.statusCode()}" + if (answer.isNotEmpty()) " $answer" else ""
    }
}

/** Some failures carry no message (an unknown host): their kind then. */
private fun reason(e: Throwable) = e.message ?: e::class.simpleName

private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
