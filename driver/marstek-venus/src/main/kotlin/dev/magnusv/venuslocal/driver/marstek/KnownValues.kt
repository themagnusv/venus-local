package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The newest known value of each setting: a fresh reading, or what was last written. One per device,
 * so values survive capability rebuilds, and encoders can use one setting's value when a command
 * carries two (local API on/off and its port).
 */
internal class KnownValues(private val scope: CoroutineScope, private val readings: Flow<RuntimeInfo>, private val model: VenusModel) {
    private val values = ConcurrentHashMap<SettingId, MutableStateFlow<Any?>>()

    /** What this device last sent for each setting, kept even when the write failed. */
    private val written = ConcurrentHashMap<SettingId, Any>()

    /** The value of [id], kept up to date from every reading through [read] (null: no reading carries it). */
    fun <T> flow(id: SettingId, read: (VenusModel.(RuntimeInfo) -> T?)?): MutableStateFlow<T?> {
        val flow = values.computeIfAbsent(id) {
            MutableStateFlow<Any?>(null).also { value ->
                if (read != null) scope.launch { readings.collect { r -> model.read(r)?.let { value.value = it } } }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return flow as MutableStateFlow<T?>
    }

    /** Called before a write goes out. */
    fun wrote(id: SettingId, value: Any) {
        written[id] = value
    }

    /**
     * The value to send along when one command carries two settings: what this device last sent for
     * it, else the latest reading. Readings reach [flow] asynchronously and can lag a write by a moment.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> forEncoding(id: SettingId): T? = (written[id] ?: values[id]?.value) as T?
}
