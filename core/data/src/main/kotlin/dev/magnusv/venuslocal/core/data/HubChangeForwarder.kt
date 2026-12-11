package dev.magnusv.venuslocal.core.data

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.change.ChangeForwarder
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.device.setting.SettingRejectedException
import dev.magnusv.venuslocal.core.hubapi.ChangeResultDto
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubException
import dev.magnusv.venuslocal.core.hubapi.client
import dev.magnusv.venuslocal.core.hubapi.toDto
import kotlinx.serialization.json.JsonPrimitive

/**
 * Hands changes to the home server while it reaches the battery: the server applies them with its own
 * copy of the battery, through the one queue every phone and integration shares, so only the server
 * talks to the battery over MQTT. Changes stay on the phone while Bluetooth is open (it can read the
 * result back directly), for what the server doesn't do (timed runs, firmware, factory reset), and
 * for what this server doesn't offer (an older server, or a route only the testing switch shows).
 */
class HubChangeForwarder(private val hub: HubConnection, private val device: Device) : ChangeForwarder {
    override suspend fun forward(change: Change): Result<Unit>? {
        if (!device.remoteControl.value || device.configLink.value == ConfigLinkState.Ready) return null
        val client = hub.client() ?: return null
        // The server knows a battery by its Bluetooth MAC, like the hub's MQTT link.
        val id = device.identity.addresses.bluetooth?.replace(":", "")?.lowercase()?.takeIf { it.length == 12 } ?: return null
        val call: suspend () -> ChangeResultDto = when (change) {
            is Change.SetToggle -> { { client.setSetting(id, change.setting.name, JsonPrimitive(change.on)) } }
            is Change.SetNumber -> { { client.setSetting(id, change.setting.name, JsonPrimitive(change.value)) } }
            is Change.SelectMode -> { { client.setMode(id, change.mode.name) } }
            is Change.SaveRule -> { { client.saveRule(id, change.rule.toDto()) } }
            is Change.DeleteRule -> { { client.deleteRule(id, change.slot) } }
            is Change.SetClock -> { { client.syncClock(id) } }
            else -> return null
        }
        val outcome = try {
            call()
        } catch (e: HubException) {
            return when (e.status) {
                // Not offered by this server: do it here.
                404, 405, 422 -> null
                409 -> Result.failure(if (change is Change.SetToggle || change is Change.SetNumber) SettingRejectedException(change.settingId()) else e)
                else -> Result.failure(e)
            }
        }
        if (!outcome.ok) return Result.failure(HubException(outcome.error ?: "The change didn't apply"))
        // The server read the battery back after the change; take that reading now rather than at the next pull.
        runCatching { device.refresh() }
        return Result.success(Unit)
    }

    private fun Change.settingId() = when (this) {
        is Change.SetToggle -> setting
        is Change.SetNumber -> setting
        else -> error("not a setting change")
    }
}
