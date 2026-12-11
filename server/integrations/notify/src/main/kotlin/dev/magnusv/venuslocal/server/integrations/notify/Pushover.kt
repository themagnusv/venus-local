package dev.magnusv.venuslocal.server.integrations.notify

import dev.magnusv.venuslocal.server.integration.Field
import dev.magnusv.venuslocal.server.integration.Integration
import dev.magnusv.venuslocal.server.integration.IntegrationFactory
import dev.magnusv.venuslocal.server.integration.Settings
import dev.magnusv.venuslocal.server.integration.Severity
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest

/**
 * Alerts as Pushover notifications: `PUSHOVER_TOKEN` (an application's API token) and `PUSHOVER_USER`
 * (your user or group key). Warnings go out with high priority. [api] is Pushover's API (a test server in tests).
 */
class PushoverFactory(private val api: String = "https://api.pushover.net") : IntegrationFactory {
    override val id = "pushover"
    override val fields = listOf(Field("PUSHOVER_TOKEN", secret = true, required = true), Field("PUSHOVER_USER", secret = true, required = true))

    override fun create(settings: Settings): Integration? {
        val token = settings["PUSHOVER_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val user = settings["PUSHOVER_USER"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val endpoint = URI.create("$api/1/messages.json")
        return sendingAlerts(id, endpoint.host) { alert ->
            val form = mapOf(
                "token" to token,
                "user" to user,
                // Pushover's limits; a long battery-failure report is cut, not refused.
                "title" to alert.title.take(250),
                "message" to alert.message.take(1024),
                "priority" to if (alert.severity == Severity.Warning) "1" else "0",
            ).entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, Charsets.UTF_8)}" }
            HttpRequest.newBuilder(endpoint)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
        }
    }
}
