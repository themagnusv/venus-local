package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/**
 * Last known contents of the device's 10 schedule slots. Shared because the schedule screen, the
 * UPS mode (slot 9) and the reported work mode all depend on it. Null until first read.
 */
internal class ScheduleStore(private val persisted: Persisted? = null) {
    /** Where the last read is kept between app starts, so UPS vs Manual is right before Bluetooth connects. */
    interface Persisted {
        fun load(): ByteArray?
        fun save(payload: ByteArray)
    }

    private val _payload = MutableStateFlow(persisted?.load()?.takeIf { runCatching { ScheduleCodec.decode(it) }.isSuccess })
    /** The raw read the slots were decoded from; shared with other phones as is. */
    val payload: StateFlow<ByteArray?> = _payload.asStateFlow()

    private val _slots = MutableStateFlow(_payload.value?.let(ScheduleCodec::decode))
    val slots: StateFlow<List<ScheduleCodec.Slot>?> = _slots.asStateFlow()

    /** When the battery reported what's stored now. */
    private var reportedAt: Instant? = null

    /**
     * Takes a fresh read. [at] is when the battery reported it: a report older than the one already
     * taken is ignored, so a status still on its way through a collector can't undo a newer write.
     */
    @Synchronized
    fun update(payload: ByteArray, at: Instant = Instant.now()) {
        if (reportedAt?.isAfter(at) == true) return
        reportedAt = at
        _slots.value = ScheduleCodec.decode(payload)
        _payload.value = payload
        persisted?.save(payload)
    }

    val ups: ScheduleCodec.Slot? get() = _slots.value?.firstOrNull { it.index == ScheduleCodec.UPS_SLOT }
}
