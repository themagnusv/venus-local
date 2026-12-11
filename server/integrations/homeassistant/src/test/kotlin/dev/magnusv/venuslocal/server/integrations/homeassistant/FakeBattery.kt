package dev.magnusv.venuslocal.server.integrations.homeassistant

import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.ConfigSession
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingUnit
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.core.model.BatteryActivity
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.server.integration.Battery
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList

/** A battery with an LED, a reserve, a backup output, two modes and a clock; records the changes it's asked for. */
class FakeBattery(override val id: String = "0a1b2c3de4f5") : Battery {
    override val name = "Garage battery"
    override val model = "Venus E 3.0"
    override val firmware = "151"
    val changes = CopyOnWriteArrayList<Change>()
    /** The outcome every change gets. */
    var outcome: Result<Unit> = Result.success(Unit)

    private fun toggle(id: SettingId, initial: Boolean) = object : ToggleSetting {
        override val id = id
        override val value = MutableStateFlow<Boolean?>(initial)
        override val readable = true
        override suspend fun set(value: Boolean) = Result.success(Unit)
    }

    val led = toggle(SettingId.LedLight, true)
    val backup = toggle(SettingId.BackupPower, true)
    val dod = object : NumberSetting {
        override val id = SettingId.DepthOfDischarge
        override val value = MutableStateFlow<Int?>(88)
        override val readable = true
        override val range = 30..88
        override val step = 1
        override val unit = SettingUnit.Percent
        override suspend fun set(value: Int) = Result.success(Unit)
    }
    private val modes = object : WorkModeControl {
        override val supported = listOf(WorkMode.SelfConsumption, WorkMode.Ups)
        override val current = MutableStateFlow<WorkMode?>(WorkMode.Ups)
        override suspend fun select(mode: WorkMode) = Result.success(Unit)
    }
    private val clock = object : ClockControl {
        override suspend fun setTime(time: LocalDateTime) = Result.success(Unit)
    }

    val status = MutableStateFlow<BatteryStatus?>(
        BatteryStatus(Instant.parse("2026-11-29T12:00:00Z"), 80, BatteryActivity.Charging, gridPower = Power(-500), workMode = WorkMode.Ups),
    )

    override val device: Device = object : Device {
        override val identity = DeviceIdentity(id, "marstek-venus", model, name, DeviceAddresses())
        override val status = this@FakeBattery.status
        override val online = MutableStateFlow(true)
        override val configLink = MutableStateFlow(ConfigLinkState.Idle)
        override val capabilities = MutableStateFlow(Capabilities(listOf(modes, clock), listOf(led, backup, dod)))
        override fun openConfigSession() = ConfigSession {}
        override suspend fun refresh() = Unit
        override fun close() = Unit
    }

    override suspend fun apply(change: Change): Result<Unit> {
        changes += change
        return outcome
    }
}
