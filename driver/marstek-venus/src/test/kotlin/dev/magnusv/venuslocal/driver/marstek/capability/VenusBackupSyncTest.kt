package dev.magnusv.venuslocal.driver.marstek.capability

import dev.magnusv.venuslocal.core.device.driver.ConfigBackupSink
import dev.magnusv.venuslocal.driver.marstek.VenusModel
import dev.magnusv.venuslocal.driver.marstek.hm.RuntimeInfo
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VenusBackupSyncTest {
    /** 0x0A read layout: 10 × 8 bytes. Slot 9 is UPS all day at 1700 W, the rest empty. */
    private val schedule = ScheduleCodec.decode(
        ByteArray(80).also { p ->
            val o = 9 * 8
            p[o + 2] = 23; p[o + 3] = 59; p[o + 4] = 0x7F
            p[o + 5] = (-1700 and 0xFF).toByte(); p[o + 6] = ((-1700 shr 8) and 0xFF).toByte(); p[o + 7] = 1
        },
    )
    private val reading = RuntimeInfo.parse(ByteArray(STATE_PAYLOAD), VenusModel.VenusE3)
        .copy(workMode = 1, depthOfDischarge = 88, localApiEnabled = true, localApiPort = 30000)

    @Test
    fun `fields use the vendor backup's own encoding`() {
        val fields = VenusBackupSync.fields(reading, schedule)
        // As the vendor app uploaded them for this battery.
        assertEquals("bt=00:00,et=23:59,wk=127,vv=-1700,as=1", fields["nm.9"])
        assertEquals("bt=00:00,et=00:00,wk=0,vv=0,as=0", fields["nm.0"])
        assertEquals(mapOf("wm" to "1", "dv" to "88", "ap" to "1", "po" to "30000"), fields.filterKeys { !it.startsWith("nm.") })
    }

    @Test
    fun `pushes once readings settle, and again when they change`() = runTest {
        val pushed = mutableListOf<Map<String, String>>()
        val runtime = MutableStateFlow<RuntimeInfo?>(null)
        VenusBackupSync(
            runtime, MutableStateFlow(schedule), MutableStateFlow("123456789012345678901234"),
            ConfigBackupSink { _, fields -> pushed += fields }, backgroundScope, log = {},
        )

        runtime.value = reading
        runtime.value = reading.copy(depthOfDischarge = 87)
        runCurrent()
        assertEquals(0, pushed.size) // still settling
        advanceTimeBy(3_500)
        assertEquals(listOf("87"), pushed.map { it["dv"] })

        runtime.value = reading.copy(depthOfDischarge = 87) // same state again: nothing to send
        runtime.value = null // link closed: nothing to send either
        advanceTimeBy(10_000)
        assertEquals(1, pushed.size)
    }

    private companion object {
        const val STATE_PAYLOAD = 0x8b - 5
    }
}
