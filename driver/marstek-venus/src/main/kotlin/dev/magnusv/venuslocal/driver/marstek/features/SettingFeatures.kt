package dev.magnusv.venuslocal.driver.marstek.features

import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingRejectedException
import dev.magnusv.venuslocal.core.device.setting.SettingUnit
import dev.magnusv.venuslocal.driver.marstek.KnownValues
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import dev.magnusv.venuslocal.driver.marstek.hm.HmCommand
import dev.magnusv.venuslocal.driver.marstek.hm.HmRequests
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttCommands
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttRejectedException
import dev.magnusv.venuslocal.driver.marstek.spec.Action
import dev.magnusv.venuslocal.driver.marstek.spec.Channel
import dev.magnusv.venuslocal.driver.marstek.spec.Feature
import dev.magnusv.venuslocal.driver.marstek.spec.FirmwareRange
import dev.magnusv.venuslocal.driver.marstek.spec.RoutesBuilder
import dev.magnusv.venuslocal.driver.marstek.spec.Verified
import dev.magnusv.venuslocal.driver.marstek.spec.anyFirmware
import dev.magnusv.venuslocal.driver.marstek.spec.feature
import dev.magnusv.venuslocal.driver.marstek.spec.from
import dev.magnusv.venuslocal.driver.marstek.spec.on
import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusA
import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusD
import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusE
import dev.magnusv.venuslocal.driver.marstek.VenusModel.VenusE3

/**
 * A setting: what it is, how its value is read, and every way to change it.
 *
 * Values are read from the shared readings (Bluetooth STATE or the MQTT status, see [RuntimeInfo]).
 * A write is sent once and confirmed by reading the value back wherever the channel allows it;
 * resending is what wedges the battery.
 */
internal class SettingSpec<T>(
    val id: SettingId,
    val kind: SettingKind,
    val feature: Feature<T>,
    /** Null when no reading carries the value; then the last value written is shown. */
    val read: (VenusModel.(RuntimeInfo) -> T?)?,
    /** Whether a written value can be read back; false when the write itself cuts the link. */
    val verify: (T) -> Boolean,
    /** Name for a setting that isn't one of [SettingId.wellKnown]; see [dev.magnusv.venuslocal.core.device.setting.Setting.title]. */
    val title: String? = null,
)

internal sealed interface SettingKind {
    data object Toggle : SettingKind
    class Number(val range: VenusModel.() -> IntRange, val step: Int, val unit: SettingUnit) : SettingKind
    class Choice(val options: VenusModel.() -> List<Int>, val unit: SettingUnit) : SettingKind
}

internal object SettingFeatures {
    val BackupPower = toggle(SettingId.BackupPower, read = { it.backupPower }) {
        bluetoothCommand(BLUETOOTH_MODELS, HmCommand.BACKUP_POWER) { HmRequests.flag(it) }
        mqttCommand { MqttCommands.backupPower(it) }
    }

    val DepthOfDischarge = number(SettingId.DepthOfDischarge, { depthOfDischarge }, 1, SettingUnit.Percent, read = { it.depthOfDischarge }) {
        bluetoothCommand(BLUETOOTH_MODELS, HmCommand.DEPTH_OF_DISCHARGE) { HmRequests.percent(it) }
        wifi(firmware = from(SYS_FIRMWARE), readable = false) { api.setDepthOfDischarge(it) }
        mqttCommand { MqttCommands.depthOfDischarge(it) }
    }

    val MaxChargePower = number(SettingId.MaxChargePower, { 0..maxPower }, 50, SettingUnit.Watts, read = { it.chargeLimit }) {
        bluetoothCommand(BLUETOOTH_MODELS, HmCommand.CHARGE_LIMIT) { HmRequests.watts(it) }
        mqttCommand { MqttCommands.chargeLimit(it) }
    }

    /** The E 3.0 ignores the free discharge limit; it follows the power class instead. */
    val MaxDischargePower = number(SettingId.MaxDischargePower, { 0..maxPower }, 50, SettingUnit.Watts, read = { it.dischargeLimit }) {
        bluetoothCommand(setOf(VenusA, VenusD, VenusE), HmCommand.DISCHARGE_LIMIT) { HmRequests.watts(it) }
    }

    /** The E 3.0 mirrors the power class into its discharge-limit field, which makes it readable there. */
    val PowerClass = choice(SettingId.PowerClass, { powerClasses }, SettingUnit.Watts,
        read = { r -> if (this == VenusE3) r.dischargeLimit?.takeIf { it in powerClasses } else null }) {
        // Control 148 ignores 0x15: no acknowledgement, no change.
        bluetoothCommand(setOf(VenusE3), HmCommand.POWER_CLASS, firmware = from(SYS_FIRMWARE)) { HmRequests.watts(it) }
        bluetoothCommand(setOf(VenusA, VenusD, VenusE), HmCommand.POWER_CLASS, readable = false) { HmRequests.watts(it) }
        wifi(firmware = from(SYS_FIRMWARE), readable = false) { api.setPowerClass(it) }
        // Control 148 refuses classes the unit doesn't offer (600 W) with ret=0.
        mqttCommand { MqttCommands.powerClass(it) }
    }

    /** One command sets both; each keeps the other's current value. Control 148 ignores it over MQTT; from 150 the status reports it. */
    private val PeakShavingRoutes = feature<Nothing>("PeakShaving") {
        bluetooth(MODERN_BLUETOOTH, firmware = from(150), readable = false)
        mqtt(MODERN_BLUETOOTH, firmware = from(150), verified = emptySet())
    }

    val PeakShaving = toggle(SettingId.PeakShaving, read = null, sharing = PeakShavingRoutes) {
        bluetoothCommand(HmCommand.PEAK_SHAVING) { on -> HmRequests.peakShaving(on, current(SettingId.PeakShavingLimit) ?: PEAK_SHAVING_WATTS) }
        mqttCommand { on -> MqttCommands.peakShaving(on, current(SettingId.PeakShavingLimit) ?: PEAK_SHAVING_WATTS) }
    }

    val PeakShavingLimit = number(SettingId.PeakShavingLimit, { 0..maxPower }, 50, SettingUnit.Watts, read = null, sharing = PeakShavingRoutes) {
        bluetoothCommand(HmCommand.PEAK_SHAVING) { watts -> HmRequests.peakShaving(current(SettingId.PeakShaving) ?: false, watts) }
        mqttCommand { watts -> MqttCommands.peakShaving(current(SettingId.PeakShaving) ?: false, watts) }
    }

    val GridTargetOffset = number(SettingId.GridTargetOffset, { -maxPower..maxPower }, 10, SettingUnit.Watts, read = { it.selfControlOffset }) {
        bluetoothCommand(MODERN_BLUETOOTH, HmCommand.SELF_CONTROL_OFFSET) { HmRequests.signedWatts(it) }
    }

    val SurplusFeedIn = toggle(SettingId.SurplusFeedIn, read = { it.surplusFeedIn }) {
        bluetoothCommand(setOf(VenusA, VenusD), HmCommand.SURPLUS_FEED_IN) { HmRequests.flag(it) }
        mqttCommand(setOf(VenusA, VenusD), verified = emptySet()) { MqttCommands.surplusFeedIn(it) }
    }

    val LedLight = toggle(SettingId.LedLight, read = { it.ledOn }) {
        bluetoothCommand(MODERN_BLUETOOTH, HmCommand.LED) { HmRequests.flag(it) }
        wifi(firmware = from(SYS_FIRMWARE), readable = false) { api.setLed(it) }
        mqttCommand { MqttCommands.led(it) }
    }

    /**
     * Off can't be read back over Bluetooth: the command closes the link it was sent on. Over MQTT
     * Bluetooth goes off and comes back on without a restart, but the status's `ble` field doesn't
     * follow it (it read 1 both while off and while advertising).
     */
    val Bluetooth = toggle(SettingId.Bluetooth, read = { it.bluetoothEnabled }, verify = { on -> on }) {
        bluetoothCommand(BLUETOOTH_MODELS, HmCommand.BLUETOOTH) { HmRequests.bluetooth(it) }
        wifi(firmware = from(SYS_FIRMWARE), readable = false) { api.setBluetooth(it) }
        mqttCommand(readable = false) { MqttCommands.bluetooth(it) }
    }

    /** One command sets both; each keeps the other's current value. */
    private val LocalApiRoutes = feature<Nothing>("LocalApi") {
        bluetooth(BLUETOOTH_MODELS)
        mqtt()
    }

    val LocalApi = toggle(SettingId.LocalApi, read = { it.localApiEnabled }, sharing = LocalApiRoutes) {
        bluetoothCommand(HmCommand.LOCAL_API) { on -> HmRequests.localApi(on, current(SettingId.LocalApiPort) ?: LOCAL_API_PORT) }
        mqttCommand { on -> MqttCommands.localApi(on, current(SettingId.LocalApiPort) ?: LOCAL_API_PORT) }
    }

    val LocalApiPort = number(SettingId.LocalApiPort, { 1024..65535 }, 1, SettingUnit.None, read = { it.localApiPort }, sharing = LocalApiRoutes) {
        bluetoothCommand(HmCommand.LOCAL_API) { port -> HmRequests.localApi(current(SettingId.LocalApi) ?: true, port) }
        mqttCommand { port -> MqttCommands.localApi(current(SettingId.LocalApi) ?: true, port) }
    }

    val all: List<SettingSpec<*>> = listOf(
        BackupPower, DepthOfDischarge, MaxChargePower, MaxDischargePower, PowerClass, PeakShaving, PeakShavingLimit,
        GridTargetOffset, SurplusFeedIn, LedLight, Bluetooth, LocalApi, LocalApiPort,
    )

    private const val PEAK_SHAVING_WATTS = 600
    private const val LOCAL_API_PORT = 30000
}

/** What an encoder may look at besides the value it encodes. */
internal class EncodeScope(private val ctx: VenusContext) {
    /** Another setting's current value, e.g. the port when switching the local API on; see [KnownValues.forEncoding]. */
    fun <V> current(id: SettingId): V? = ctx.known.forEncoding(id)
}

/** Builds the write actions of one setting; each confirms the value by reading it back where it can. */
internal class SettingActions<T>(
    private val id: SettingId,
    private val read: (VenusModel.(RuntimeInfo) -> T?)?,
    private val verify: (T) -> Boolean,
) {
    fun bluetooth(command: Int, encode: EncodeScope.(T) -> ByteArray) = Action.Bluetooth<T> { target ->
        val reader = read?.takeIf { verify(target) }
        session.send(command, EncodeScope(ctx).encode(target))
        val applied = reader == null || session.awaitRuntime { r -> ctx.model.reader(r) == target }
        if (!applied) throw SettingRejectedException(id)
    }

    fun mqtt(encode: EncodeScope.(T) -> String) = Action.Mqtt<T> { target ->
        val reader = read?.takeIf { verify(target) }
        try {
            link.write(EncodeScope(ctx).encode(target)) { status -> reader?.let { ctx.model.it(status.toRuntime()) }?.let { it == target } }
        } catch (e: MqttRejectedException) {
            throw SettingRejectedException(id)
        }
    }
}

/** Routes of a setting with its own feature: where each command applies, and the command. */
internal class SettingRoutes<T>(private val actions: SettingActions<T>) : RoutesBuilder<T>() {
    fun bluetoothCommand(
        models: Set<VenusModel>,
        command: Int,
        firmware: FirmwareRange = anyFirmware,
        readable: Boolean = true,
        encode: EncodeScope.(T) -> ByteArray,
    ) = route(Channel.Bluetooth, models, firmware, readable, action = actions.bluetooth(command, encode))

    fun mqttCommand(
        models: Set<VenusModel> = MQTT_MODELS,
        firmware: FirmwareRange = anyFirmware,
        readable: Boolean = true,
        verified: Set<Verified> = setOf(VenusE3 on 148),
        encode: EncodeScope.(T) -> String,
    ) = route(Channel.Mqtt, models, firmware, readable, verified, action = actions.mqtt(encode))
}

/** Commands of a setting that shares its routes with another one (one battery command sets both). */
internal class SharedSettingActions<T>(private val actions: SettingActions<T>) {
    val byChannel = mutableMapOf<Channel, Action<T>>()
    fun bluetoothCommand(command: Int, encode: EncodeScope.(T) -> ByteArray) {
        byChannel[Channel.Bluetooth] = actions.bluetooth(command, encode)
    }
    fun mqttCommand(encode: EncodeScope.(T) -> String) {
        byChannel[Channel.Mqtt] = actions.mqtt(encode)
    }
}

private fun <T> setting(
    id: SettingId, kind: SettingKind, read: (VenusModel.(RuntimeInfo) -> T?)?, verify: (T) -> Boolean,
    routes: SettingRoutes<T>.() -> Unit,
): SettingSpec<T> {
    val builder = SettingRoutes(SettingActions(id, read, verify)).apply(routes)
    return SettingSpec(id, kind, Feature(id.name, builder.routes), read, verify)
}

private fun <T> shared(
    id: SettingId, kind: SettingKind, read: (VenusModel.(RuntimeInfo) -> T?)?, sharing: Feature<Nothing>,
    actions: SharedSettingActions<T>.() -> Unit,
): SettingSpec<T> {
    val byChannel = SharedSettingActions(SettingActions(id, read) { true }).apply(actions).byChannel
    val feature = Feature(sharing.name, sharing.routes.mapNotNull { r -> byChannel[r.channel]?.let { r.withAction(it) } })
    return SettingSpec(id, kind, feature, read, verify = { true })
}

private fun toggle(
    id: SettingId, read: (VenusModel.(RuntimeInfo) -> Boolean?)?, verify: (Boolean) -> Boolean = { true },
    routes: SettingRoutes<Boolean>.() -> Unit,
) = setting(id, SettingKind.Toggle, read, verify, routes)

private fun toggle(
    id: SettingId, read: (VenusModel.(RuntimeInfo) -> Boolean?)?, sharing: Feature<Nothing>,
    actions: SharedSettingActions<Boolean>.() -> Unit,
) = shared(id, SettingKind.Toggle, read, sharing, actions)

private fun number(
    id: SettingId, range: VenusModel.() -> IntRange, step: Int, unit: SettingUnit, read: (VenusModel.(RuntimeInfo) -> Int?)?,
    routes: SettingRoutes<Int>.() -> Unit,
) = setting(id, SettingKind.Number(range, step, unit), read, { true }, routes)

private fun number(
    id: SettingId, range: VenusModel.() -> IntRange, step: Int, unit: SettingUnit, read: (VenusModel.(RuntimeInfo) -> Int?)?,
    sharing: Feature<Nothing>, actions: SharedSettingActions<Int>.() -> Unit,
) = shared(id, SettingKind.Number(range, step, unit), read, sharing, actions)

private fun choice(
    id: SettingId, options: VenusModel.() -> List<Int>, unit: SettingUnit, read: (VenusModel.(RuntimeInfo) -> Int?)?,
    routes: SettingRoutes<Int>.() -> Unit,
) = setting(id, SettingKind.Choice(options, unit), read, { true }, routes)
