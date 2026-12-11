package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.capability.ClockControl
import dev.magnusv.venuslocal.core.device.capability.ScheduleControl
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.Power
import dev.magnusv.venuslocal.core.model.ScheduleAction
import dev.magnusv.venuslocal.core.model.ScheduleRule
import dev.magnusv.venuslocal.driver.marstek.MarstekVenusDriver
import dev.magnusv.venuslocal.driver.marstek.VenusDriverConstants
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import dev.magnusv.venuslocal.driver.marstek.assertSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Pins every MQTT request the driver sends for every control it offers, per model and firmware:
 * the bytes that reach the battery. Review the snapshot diff like code.
 */
class MqttCommandSnapshotTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun close() = scope.cancel()

    @Test fun `MQTT requests per control`() = runBlocking {
        val text = buildString {
            for ((model, firmware, untested) in UNITS) {
                appendLine("## ${model.name} on $firmware${if (untested) ", untested routes shown" else ""}")
                append(exercise(model, firmware, untested))
            }
        }
        assertSnapshot("mqtt-commands", text)
    }

    /** Uses every control once, in a fixed order, and lists what went out for each. */
    private suspend fun exercise(model: VenusModel, firmware: Int, untested: Boolean): String = buildString {
        // The battery reports its firmware in the status; the device follows that.
        val hub = FakeHub(FakeHub.fixture().replace("dev_n=148", "dev_n=$firmware"))
        val device = open(model, firmware, hub, untested)
        try {
            await { device.capabilities.value.get<WorkModeControl>() }
            delay(300) // the last capability rebuild after the hub link turns up
            val caps = device.capabilities.value
            suspend fun record(label: String, action: suspend () -> Result<Unit>) {
                val before = hub.sent.size
                val result = action()
                val sent = hub.sent.drop(before).joinToString(" | ").ifEmpty { "(nothing)" }
                appendLine("$label: $sent -> " + (result.exceptionOrNull()?.let { "failed: ${it::class.simpleName}" } ?: "ok"))
            }
            for (setting in caps.settings.sortedBy { it.id.name }) {
                val name = setting.id.name
                when (setting) {
                    is ToggleSetting -> {
                        record("$name off") { setting.set(false) }
                        record("$name on") { setting.set(true) }
                    }
                    is ChoiceSetting -> setting.options.forEach { o -> record("$name $o") { setting.set(o) } }
                    is NumberSetting -> {
                        val mid = setting.range.first + (setting.range.last - setting.range.first) / 2 / setting.step * setting.step
                        record("$name $mid") { setting.set(mid) }
                    }
                }
            }
            caps.get<WorkModeControl>()?.let { modes -> modes.supported.forEach { m -> record("mode $m") { modes.select(m) } } }
            caps.get<ScheduleControl>()?.let { schedule ->
                val rule = ScheduleRule(1, LocalTime.of(2, 5), LocalTime.of(3, 45), setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
                    ScheduleAction.Discharge, Power(800), enabled = true)
                record("rule save") { schedule.save(rule) }
                record("rule delete") { schedule.delete(1) }
            }
            caps.get<ClockControl>()?.let { clock -> record("clock") { clock.setTime(LocalDateTime.of(2026, 11, 29, 9, 5, 7)) } }
        } finally {
            device.close()
        }
    }

    private fun open(model: VenusModel, firmware: Int, hub: FakeHub, untested: Boolean): Device = MarstekVenusDriver().open(
        DeviceIdentity(
            id = "0a1b2c3de4f5", driverId = VenusDriverConstants.DRIVER_ID, model = model.displayName, name = "Test",
            addresses = DeviceAddresses(host = null, port = null, bluetooth = "0A:1B:2C:3D:E4:F5"),
            properties = mapOf(VenusDriverConstants.PROP_MODEL to model.name, VenusDriverConstants.PROP_FIRMWARE to "$firmware"),
        ),
        DriverEnvironment(
            scope, ble = null,
            network = object : LocalNetwork {
                override fun localIpv4(): String? = null
                override fun prefixLength(): Int? = null
            },
            mqtt = hub, untested = MutableStateFlow(untested),
        ),
    )

    private suspend fun <T> await(block: () -> T?): T = withTimeout(5_000) {
        var value = block()
        while (value == null) { delay(20); value = block() }
        value
    }

    private companion object {
        val UNITS = listOf(
            Triple(VenusModel.VenusE3, 148, false),
            Triple(VenusModel.VenusE3, 151, false),
            Triple(VenusModel.VenusE3, 401, false),
            Triple(VenusModel.VenusD, 151, true),
            Triple(VenusModel.VenusA, 151, true),
            Triple(VenusModel.VenusE, 151, true),
        )
    }
}
