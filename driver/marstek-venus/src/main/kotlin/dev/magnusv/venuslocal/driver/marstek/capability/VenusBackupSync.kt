package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.driver.ConfigBackupSink
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Keeps the configuration backup that firmware 148 fetches from its cloud (here: the home server's
 * stand-in) in line with the battery. The firmware restores that backup after settings changes, so
 * a stale copy would undo them (docs/ble-protocol.md §8).
 *
 * Mirrors what the battery reports over Bluetooth, not what was asked of it, so changes from any
 * client end up in the backup. Only fields whose meaning is known are sent; the rest of the backup,
 * the Wi-Fi credentials included, stays as the vendor app wrote it.
 */
@OptIn(FlowPreview::class)
internal class VenusBackupSync(
    runtime: Flow<RuntimeInfo?>,
    slots: Flow<List<ScheduleCodec.Slot>?>,
    serial: Flow<String?>,
    private val sink: ConfigBackupSink,
    scope: CoroutineScope,
    private val log: (String) -> Unit,
) {
    init {
        scope.launch {
            // Live readings only: [runtime] is null while no Bluetooth link is open.
            combine(runtime.filterNotNull(), slots, serial) { reading, schedule, id -> id?.let { it to fields(reading, schedule) } }
                .filterNotNull()
                .distinctUntilChanged()
                // A change is followed by read-backs and a schedule reload; push once it's all in.
                .debounce(SETTLE_MILLIS)
                .collectLatest { (id, fields) -> push(id, fields) }
        }
    }

    private suspend fun push(serial: String, fields: Map<String, String>) {
        repeat(ATTEMPTS) { attempt ->
            try {
                sink.update(serial, fields)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Backup sync failed (attempt ${attempt + 1}): ${e.message}")
                delay(RETRY_MILLIS)
            }
        }
    }

    companion object {
        private const val SETTLE_MILLIS = 3_000L
        private const val RETRY_MILLIS = 30_000L
        private const val ATTEMPTS = 3

        /** Backup fields for a STATE reading and the 10 schedule slots, in the backup's own encoding. */
        fun fields(reading: RuntimeInfo, slots: List<ScheduleCodec.Slot>?): Map<String, String> = buildMap {
            reading.workMode?.let { put("wm", it.toString()) }
            reading.depthOfDischarge?.let { put("dv", it.toString()) }
            reading.localApiEnabled?.let { put("ap", if (it) "1" else "0") }
            reading.localApiPort?.let { put("po", it.toString()) }
            slots?.takeIf { it.size == ScheduleCodec.SLOT_COUNT }?.forEach { put("nm.${it.index}", slotText(it)) }
        }

        /** `bt=00:00,et=23:59,wk=127,vv=-1700,as=1`: the slot exactly as the device stores it. */
        fun slotText(slot: ScheduleCodec.Slot): String {
            val raw = ScheduleCodec.encode(slot.rule)
            val power = (raw[7].toInt() and 0xFF) or (raw[8].toInt() shl 8)
            return "bt=%02d:%02d,et=%02d:%02d,wk=%d,vv=%d,as=%d".format(
                raw[2].toInt(), raw[3].toInt(), raw[4].toInt(), raw[5].toInt(), raw[6].toInt() and 0xFF, power.toShort().toInt(), raw[9].toInt(),
            )
        }
    }
}
