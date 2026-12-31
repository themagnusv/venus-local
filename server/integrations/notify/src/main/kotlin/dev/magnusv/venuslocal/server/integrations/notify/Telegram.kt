package dev.magnusv.venuslocal.server.integrations.notify

import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Field
import dev.magnusv.venuslocal.server.integration.Integration
import dev.magnusv.venuslocal.server.integration.IntegrationFactory
import dev.magnusv.venuslocal.server.integration.Settings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpRequest

/**
 * Alerts as Telegram messages from your own bot: `TELEGRAM_BOT_TOKEN` (from @BotFather) and
 * `TELEGRAM_CHAT_ID` (the chat the bot writes to; it must have been started there). The all-clear
 * alerts (charge recovered, back online, grid back) arrive silently; the rest, grid power lost too, with
 * a sound. [api] is Telegram's Bot API (a test server in tests).
 */
class TelegramFactory(private val api: String = "https://api.telegram.org") : IntegrationFactory {
    override val id = "telegram"
    override val fields = listOf(Field("TELEGRAM_BOT_TOKEN", secret = true, required = true), Field("TELEGRAM_CHAT_ID", required = true))

    override fun create(settings: Settings): Integration? {
        val token = settings["TELEGRAM_BOT_TOKEN"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val chat = settings["TELEGRAM_CHAT_ID"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // The token is part of the address: only the host is ever reported.
        val endpoint = URI.create("$api/bot$token/sendMessage")
        return sendingAlerts(id, endpoint.host) { alert ->
            val body = buildJsonObject {
                put("chat_id", chat)
                // Telegram's limit is 4096 characters; a long battery-failure report is cut, not refused.
                put("text", "${alert.title}\n${alert.message}".take(4096))
                put("disable_notification", alert.kind in ALL_CLEAR)
            }
            HttpRequest.newBuilder(endpoint)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
        }
    }
}

private val ALL_CLEAR = setOf(AlertKind.BatteryRecovered, AlertKind.BackOnline, AlertKind.GridBack, AlertKind.OtherServerBack)
