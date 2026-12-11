package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.setting.ChoiceSetting
import dev.magnusv.venuslocal.core.device.setting.NumberSetting
import dev.magnusv.venuslocal.core.device.setting.Setting
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingUnit
import dev.magnusv.venuslocal.core.device.setting.ToggleSetting
import dev.magnusv.venuslocal.driver.marstek.VenusContext
import dev.magnusv.venuslocal.driver.marstek.features.SettingFeatures
import dev.magnusv.venuslocal.driver.marstek.features.SettingKind
import dev.magnusv.venuslocal.driver.marstek.features.SettingSpec
import kotlinx.coroutines.flow.StateFlow

/** The settings this unit has, from [SettingFeatures]. Features the unit lacks are simply left out. */
internal fun venusSettings(ctx: VenusContext, bluetoothRestore: BluetoothRestore): List<Setting<*>> =
    SettingFeatures.all.filter { ctx.supports(it.feature) }.map { spec ->
        @Suppress("UNCHECKED_CAST")
        when (val kind = spec.kind) {
            SettingKind.Toggle -> {
                val core = SettingCore(spec as SettingSpec<Boolean>, ctx)
                if (spec.id == SettingId.Bluetooth) {
                    VenusBluetoothToggle(core, bluetoothRestore, ctx.bluetooth?.let { bt -> bt::advertising }, ctx.scope)
                } else {
                    VenusToggle(core)
                }
            }
            is SettingKind.Number -> VenusNumber(SettingCore(spec as SettingSpec<Int>, ctx), ctx.model.(kind.range)(), kind.step, kind.unit)
            is SettingKind.Choice -> VenusChoice(SettingCore(spec as SettingSpec<Int>, ctx), ctx.model.(kind.options)(), kind.unit)
        }
    }

/** A setting of this unit: its value from [VenusContext.known], changes through its spec's routes. */
internal class SettingCore<T>(private val spec: SettingSpec<T>, private val ctx: VenusContext) {
    val id: SettingId get() = spec.id
    val title: String? get() = spec.title

    private val known = ctx.known.flow(spec.id, spec.read)

    val value: StateFlow<T?> = known

    val readable: Boolean get() = spec.read != null && ctx.readable(spec.feature)

    /** A value learned some other way than a reading (e.g. Bluetooth heard advertising). */
    fun learn(value: T) {
        known.value = value
    }

    suspend fun set(target: T): Result<Unit> = runCatching {
        target?.let { ctx.known.wrote(spec.id, it) }
        ctx.perform(spec.feature, target)
        known.value = target
    }
}

internal class VenusToggle(private val core: SettingCore<Boolean>) : ToggleSetting {
    override val id get() = core.id
    override val title get() = core.title
    override val value get() = core.value
    override val readable get() = core.readable
    override suspend fun set(value: Boolean) = core.set(value)
}

internal class VenusNumber(
    private val core: SettingCore<Int>,
    override val range: IntRange,
    override val step: Int,
    override val unit: SettingUnit,
) : NumberSetting {
    override val id get() = core.id
    override val title get() = core.title
    override val value get() = core.value
    override val readable get() = core.readable
    override suspend fun set(value: Int): Result<Unit> {
        if (value !in range) return Result.failure(IllegalArgumentException("$value is outside $range"))
        return core.set(value)
    }
}

internal class VenusChoice(
    private val core: SettingCore<Int>,
    override val options: List<Int>,
    override val unit: SettingUnit,
) : ChoiceSetting {
    override val id get() = core.id
    override val title get() = core.title
    override val value get() = core.value
    override val readable get() = core.readable
    override suspend fun set(value: Int): Result<Unit> {
        if (value !in options) return Result.failure(IllegalArgumentException("$value is not an option"))
        return core.set(value)
    }
}
