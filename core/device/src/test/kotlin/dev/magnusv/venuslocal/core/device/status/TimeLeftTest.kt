package dev.magnusv.venuslocal.core.device.status

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.math.abs

class TimeLeftTest {
    private val t0 = Instant.parse("2026-11-20T19:00:00Z")

    @Test
    fun `discharging counts only the energy above the reserve`() {
        // 5120 Wh at 62% = 3174 Wh stored; 12% reserve = 614 Wh; 2560 Wh usable at 640 W = 4 h.
        assertEquals(TimeLeft.UntilReserve(Duration.ofHours(4), 12), TimeLeft.estimate(62, 5120, null, 12, -640.0))
        assertEquals(TimeLeft.UntilReserve(Duration.ofHours(2), 20), TimeLeft.estimate(50, 5000, 3000, 20, -1000.0))
    }

    @Test
    fun `charging counts the energy missing to full`() {
        // 5000 Wh, 3000 stored: 2000 Wh at 2000 W = 1 h.
        assertEquals(TimeLeft.UntilFull(Duration.ofHours(1)), TimeLeft.estimate(60, 5000, 3000, 12, 2000.0))
        assertNull(TimeLeft.estimate(100, 5000, 5000, 12, 500.0))
    }

    @Test
    fun `at or below the reserve the battery has stopped`() {
        assertEquals(TimeLeft.AtReserve(12), TimeLeft.estimate(12, 5120, null, 12, -300.0))
        assertEquals(TimeLeft.AtReserve(30), TimeLeft.estimate(31, 5000, 1490, 30, -300.0))
    }

    @Test
    fun `no estimate while idle, without capacity, or discharging with the reserve unknown`() {
        assertNull(TimeLeft.estimate(80, 5120, null, 12, -5.0))
        assertNull(TimeLeft.estimate(80, 5120, null, 12, null))
        assertNull(TimeLeft.estimate(80, null, null, 12, -500.0))
        assertNull(TimeLeft.estimate(80, 5120, null, null, -500.0))
    }

    @Test
    fun `shown time moves in coarse steps`() {
        assertEquals(Duration.ofMinutes(195), TimeLeft.rounded(Duration.ofMinutes(198)))
        assertEquals(Duration.ofMinutes(80), TimeLeft.rounded(Duration.ofMinutes(77)))
        assertEquals(Duration.ofMinutes(25), TimeLeft.rounded(Duration.ofMinutes(23)))
        assertEquals(Duration.ofMinutes(5), TimeLeft.rounded(Duration.ofMinutes(1)))
    }

    @Test
    fun `a kettle doesn't swing the rate`() {
        val rate = EnergyRate()
        var stored = 3000.0
        var last = 0.0
        // 300 W steady for 10 minutes, then 2 minutes at 2300 W.
        for (s in 0..600 step 5) { last = rate.add(t0.plusSeconds(s.toLong()), -300.0, stored)!!; stored -= 300.0 * 5 / 3600 }
        assertEquals(-300.0, last, 1.0)
        for (s in 605..720 step 5) { last = rate.add(t0.plusSeconds(s.toLong()), -2300.0, stored)!!; stored -= 2300.0 * 5 / 3600 }
        // A raw reading would jump 7-fold; the steady rate moves far less.
        assertTrue("rate $last", last > -800.0)
    }

    @Test
    fun `after enough history the rate is what the stored energy really did`() {
        val rate = EnergyRate()
        var stored = 3000.0
        var last = 0.0
        // The inverter reports 300 W, but the level falls by 360 Wh per hour.
        for (s in 0..1200 step 5) { last = rate.add(t0.plusSeconds(s.toLong()), -300.0, stored)!!; stored -= 360.0 * 5 / 3600 }
        assertEquals(-360.0, last, 2.0)
    }

    @Test
    fun `a change of direction resets the history`() {
        val rate = EnergyRate()
        rate.add(t0, -500.0, 3000.0)
        assertNull(rate.add(t0.plusSeconds(5), 800.0, 3001.0))
        assertEquals(200.0, rate.add(t0.plusSeconds(10), 200.0, 3001.0)!!, 0.01)
    }

    /**
     * Replays real readings (epoch s, SoC, battery W per line; set VL_SAMPLES to the CSV) and checks
     * how far the predicted time to reach a level was from when the battery actually got there.
     */
    @Test
    fun `replay of recorded readings`() {
        val file = System.getenv("VL_SAMPLES")?.let(::File)
        assumeTrue(file?.exists() == true)
        val rows = file!!.readLines().map { it.split(",") }.map { Triple(Instant.ofEpochSecond(it[0].toLong()), it[1].toInt(), it[2].toDouble()) }
        fun replay(from: Instant, to: Instant, target: Int, warmup: Duration, minLeft: Long) {
            val rate = EnergyRate()
            val segment = rows.filter { it.first >= from && it.first <= to }
            val reached = segment.first { it.second == target }.first
            val errors = mutableListOf<Double>()
            for ((at, soc, watts) in segment) {
                if (at >= reached) break
                val r = rate.add(at, watts, 5120.0 * soc / 100) ?: continue
                val predicted = (soc - target) * 51.2 / -r * 3600
                val actual = Duration.between(at, reached).seconds.toDouble()
                if (Duration.between(from, at) >= warmup && actual > minLeft) errors += abs(predicted - actual) / actual
            }
            errors.sort()
            println("replay $from..$to to $target%: ${errors.size} points, median error ${"%.0f".format(errors[errors.size / 2] * 100)}%, 90th ${"%.0f".format(errors[errors.size * 9 / 10] * 100)}%")
            assertTrue(errors[errors.size / 2] < 0.15)
        }
        replay(Instant.parse("2026-11-20T19:09:00Z"), Instant.parse("2026-11-20T22:10:00Z"), 75, Duration.ofMinutes(10), 600)
        replay(Instant.parse("2026-11-20T22:27:00Z"), Instant.parse("2026-11-20T22:42:00Z"), 90, Duration.ofMinutes(3), 120)
    }
}
