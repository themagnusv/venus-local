package dev.magnusv.venuslocal.feature.stats

import dev.magnusv.venuslocal.feature.stats.CellBalance.State
import org.junit.Assert.assertEquals
import org.junit.Test

class CellBalanceTest {
    // A full pack at 100 %, resting: 3363..3427 mV.
    private val cells = listOf(3411, 3377, 3379, 3381, 3381, 3427, 3382, 3402, 3420, 3373, 3410, 3363, 3373, 3394, 3410, 3399)

    @Test fun `a full pack with a 64 mV gap is fine and every cell is normal`() {
        val limits = CellBalance.limits(soc = 100, currentA = -0.4)
        assertEquals(State.Good, CellBalance.pack(cells.max() - cells.min(), limits))
        assertEquals(List(16) { State.Good }, cells.map { CellBalance.cell(it - cells.average(), limits) })
    }

    @Test fun `limits are tighter in the middle of the range`() {
        val mid = CellBalance.limits(soc = 50, currentA = 2.0)
        assertEquals(State.Good, CellBalance.pack(64, mid))
        assertEquals(State.Watch, CellBalance.pack(120, mid))
        assertEquals(State.Off, CellBalance.pack(220, mid))
        assertEquals(State.Watch, CellBalance.cell(-60.0, mid))
        // Under heavy current the wider limits apply even mid-range.
        assertEquals(State.Good, CellBalance.pack(150, CellBalance.limits(soc = 50, currentA = -25.0)))
    }
}
