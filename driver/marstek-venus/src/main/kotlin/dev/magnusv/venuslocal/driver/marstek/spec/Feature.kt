package dev.magnusv.venuslocal.driver.marstek.spec

import dev.magnusv.venuslocal.core.device.capability.FirmwareVersion
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import dev.magnusv.venuslocal.driver.marstek.ble.HmSession
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttLink
import dev.magnusv.venuslocal.driver.marstek.openapi.VenusOpenApi

/**
 * How a feature is reached. [Wifi] is the local Open API, [Mqtt] the battery's MQTT link through the
 * home hub (docs/mqtt-protocol.md). Declaration order is the preference among equally good routes.
 */
enum class Channel { Wifi, Bluetooth, Mqtt }

/**
 * One function of the battery, declared in one place: every way to reach it, on which models and
 * firmware, and what each way sends. A firmware that changes a command is one more route here.
 */
internal class Feature<in T>(val name: String, val routes: List<Route<T>>) {
    /**
     * Usable routes for this unit, best first: readable before write-only, then by channel.
     * Untested routes only with [untested] (the app's testing switch).
     */
    fun routesFor(model: VenusModel, firmware: Int, untested: Boolean = false): List<Route<T>> {
        val line = VenusFirmware.line(firmware)
        return routes
            .filter { model in it.models && it.firmware.matches(firmware, line) && (it.tested(model) || untested) }
            .sortedWith(compareByDescending<Route<T>> { it.readable }.thenBy { it.channel.ordinal })
    }

    fun supports(model: VenusModel, firmware: Int) = routesFor(model, firmware).isNotEmpty()

    /** The same routes doing something else; channels [block] leaves out are dropped. */
    fun <R> withActions(name: String, block: RoutesBuilder<R>.Actions.() -> Unit): Feature<R> {
        val actions = RoutesBuilder<R>().Actions().apply(block)
        return Feature(name, routes.mapNotNull { r -> actions.forChannel(r.channel)?.let { r.withAction(it) } })
    }

    override fun toString() = name
}

/**
 * One way to use a feature: a channel, the models and firmware it applies to, whether the value can be
 * read back over it, where it has been verified, and what it does. A route without an [action] is
 * implemented elsewhere (status polling, firmware update) and only says where the feature exists.
 */
internal class Route<in T>(
    val channel: Channel,
    val models: Set<VenusModel>,
    val firmware: FirmwareRange,
    val readable: Boolean,
    /**
     * Where this route worked on real hardware. Null: taken from the protocol references and trusted
     * on every listed model. Models not listed here only get the route with the testing switch.
     */
    val verified: Set<Verified>?,
    /** Whether the route may be used right now, e.g. only while some other state allows it. */
    val usable: (VenusContext) -> Boolean,
    val action: Action<T>?,
) {
    fun tested(model: VenusModel) = verified == null || verified.any { it.model == model }

    fun <R> withAction(action: Action<R>) = Route(channel, models, firmware, readable, verified, usable, action)
}

/** What a route does, per channel; [ctx] gives access to the rest of the device. */
internal sealed interface Action<in T> {
    class Bluetooth<in T>(val run: suspend BluetoothCall.(T) -> Unit) : Action<T>
    class Mqtt<in T>(val run: suspend MqttCall.(T) -> Unit) : Action<T>
    class Wifi<in T>(val run: suspend WifiCall.(T) -> Unit) : Action<T>
}

internal class BluetoothCall(val ctx: VenusContext, val session: HmSession)
internal class MqttCall(val ctx: VenusContext, val link: MqttLink)
internal class WifiCall(val ctx: VenusContext, val api: VenusOpenApi)

/** A model a route was verified on, and the firmware it ran. */
internal data class Verified(val model: VenusModel, val firmware: Int)

internal infix fun VenusModel.on(firmware: Int) = Verified(this, firmware)

/** Which Control firmware a route needs. */
internal sealed interface FirmwareRange {
    fun matches(firmware: Int, line: Int): Boolean

    /** Release lines [from] (inclusive) to [until] (exclusive). */
    data class Lines(val from: Int = 0, val until: Int = Int.MAX_VALUE) : FirmwareRange {
        override fun matches(firmware: Int, line: Int) = line in from until until
    }

    /** Only these exact builds, for what a special build alone has. */
    data class Builds(val codes: Set<Int>) : FirmwareRange {
        override fun matches(firmware: Int, line: Int) = firmware in codes
    }
}

internal val anyFirmware: FirmwareRange = FirmwareRange.Lines()
internal fun from(line: Int): FirmwareRange = FirmwareRange.Lines(from = line)

/**
 * Control firmware versions as the specs see them. Specs speak in release lines (148, 150, 151): a test
 * build belongs to its line (1511 = 151.1 is 151), a special build to the release it was built on.
 */
internal object VenusFirmware {
    /**
     * Special builds and the release they're built on. 401 (for Ukraine, drops the network-loss resets)
     * is 151 with those resets removed, from comparing the two images.
     */
    val SPECIAL_BUILDS = mapOf(401 to 151)

    /** 0 for an unknown version, and for a special build nobody has compared yet: only what needs no particular firmware. */
    fun line(firmware: Int): Int {
        val version = FirmwareVersion.parse(firmware.toString()) ?: return 0
        return if (version.special) SPECIAL_BUILDS[firmware] ?: 0 else version.major
    }
}

/** Collects a feature's routes; see [feature]. */
internal open class RoutesBuilder<T> {
    val routes = mutableListOf<Route<T>>()

    fun route(
        channel: Channel,
        models: Set<VenusModel>,
        firmware: FirmwareRange = anyFirmware,
        readable: Boolean = true,
        verified: Set<Verified>? = null,
        usable: (VenusContext) -> Boolean = { true },
        action: Action<T>? = null,
    ) {
        routes += Route(channel, models, firmware, readable, verified, usable, action)
    }

    /** The local Open API. */
    fun wifi(
        models: Set<VenusModel> = VenusModel.entries.toSet(),
        firmware: FirmwareRange = anyFirmware,
        readable: Boolean = true,
        run: (suspend WifiCall.(T) -> Unit)? = null,
    ) = route(Channel.Wifi, models, firmware, readable, action = run?.let { Action.Wifi(it) })

    fun bluetooth(
        models: Set<VenusModel>,
        firmware: FirmwareRange = anyFirmware,
        readable: Boolean = true,
        run: (suspend BluetoothCall.(T) -> Unit)? = null,
    ) = route(Channel.Bluetooth, models, firmware, readable, action = run?.let { Action.Bluetooth(it) })

    /**
     * MQTT through the home hub. Every value comes back in the `cd=1` status, so these routes are
     * readable unless the status doesn't follow the value. By default verified on the E 3.0 only
     * (docs/mqtt-protocol.md); the other models get the same command as an untested route.
     */
    fun mqtt(
        models: Set<VenusModel> = MQTT_MODELS,
        firmware: FirmwareRange = anyFirmware,
        readable: Boolean = true,
        verified: Set<Verified> = setOf(VenusModel.VenusE3 on 148),
        usable: (VenusContext) -> Boolean = { true },
        run: (suspend MqttCall.(T) -> Unit)? = null,
    ) = route(Channel.Mqtt, models, firmware, readable, verified, usable, run?.let { Action.Mqtt(it) })

    /** New actions for existing routes, see [Feature.withActions]. */
    inner class Actions {
        private var wifi: Action<T>? = null
        private var bluetooth: Action<T>? = null
        private var mqtt: Action<T>? = null
        fun wifi(run: suspend WifiCall.(T) -> Unit) { wifi = Action.Wifi(run) }
        fun bluetooth(run: suspend BluetoothCall.(T) -> Unit) { bluetooth = Action.Bluetooth(run) }
        fun mqtt(run: suspend MqttCall.(T) -> Unit) { mqtt = Action.Mqtt(run) }
        fun forChannel(channel: Channel): Action<T>? = when (channel) {
            Channel.Wifi -> wifi
            Channel.Bluetooth -> bluetooth
            Channel.Mqtt -> mqtt
        }
    }

    companion object {
        /** Models whose MQTT command set is known (hm2mqtt); the C has no Bluetooth and no known topic. */
        val MQTT_MODELS = setOf(VenusModel.VenusE3, VenusModel.VenusA, VenusModel.VenusD, VenusModel.VenusE)
    }
}

internal fun <T> feature(name: String, block: RoutesBuilder<T>.() -> Unit): Feature<T> =
    Feature(name, RoutesBuilder<T>().apply(block).routes)
