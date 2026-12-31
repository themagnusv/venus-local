package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairRoleTest {
    private var now = 1_000_000L

    /** Two servers that talk every 10 s until [cut]; [a] wins a tie. */
    private inner class Two {
        var a = PairRole(true) { now }
        var b = PairRole(true) { now }
        var cut = false
        var aHears = false
        var bHears = false
        var aRuns = true
        var bRuns = true

        fun run(seconds: Int) = repeat(seconds / 5) {
            now += 5_000
            if (aHears && aRuns) a.answered()
            if (bHears && bRuns) b.answered()
            if (now % 10_000 == 0L && !cut && aRuns && bRuns) {
                val (ofA, ofB) = a.answeredMillisAgo to b.answeredMillisAgo
                a.peerSays(ofB, winsTie = true)
                b.peerSays(ofA, winsTie = false)
            }
        }
    }

    @Test fun `alone it is always active and never quiet`() {
        val alone = PairRole { now }
        now += 10_000_000
        assertTrue(alone.active && alone.lastHere && !alone.onPeer)
    }

    @Test fun `the server the battery answers is active, the other one quiet`() {
        val t = Two().apply { aHears = true; run(60) }
        assertTrue(t.a.active && !t.a.onPeer)
        assertTrue(!t.b.active && t.b.onPeer)
    }

    @Test fun `the battery moves and both follow at the next exchange`() {
        val t = Two().apply { aHears = true; run(60); aHears = false; bHears = true; run(15) }
        assertTrue(t.b.active && !t.a.active && t.a.onPeer)
        assertFalse(t.a.lastHere)
        t.apply { bHears = false; aHears = true; run(15) }
        assertTrue(t.a.active && !t.b.active)
    }

    @Test fun `the active server dies and the other one takes over`() {
        val t = Two().apply { aHears = true; run(60); aRuns = false; aHears = false; run(30) }
        assertFalse(t.b.active)
        t.run(10)
        // It asks and raises alerts from here on, but silence isn't the battery's failure: it was never here.
        assertTrue(t.b.active && !t.b.onPeer && !t.b.lastHere)
        t.apply { bHears = true; run(10) }
        assertTrue(t.b.active && t.b.lastHere)
        // The first one is back, empty-handed.
        t.apply { a = PairRole(true) { now }; aRuns = true; run(15) }
        assertTrue(t.b.active && !t.a.active && t.a.onPeer)
    }

    @Test fun `a restart of the active server leaves neither quiet until the battery answers`() {
        val t = Two().apply { aHears = true; run(60); aHears = false; aRuns = false; run(60); a = PairRole(true) { now }; aRuns = true; run(180) }
        // The battery is still on A's broker and won't announce itself: A has to ask.
        assertFalse(t.a.onPeer)
        t.apply { aHears = true; run(15) }
        assertTrue(t.a.active && !t.b.active)
    }

    @Test fun `a server that just started waits to hear from the other one before it acts`() {
        val b = PairRole(true) { now }
        now += 30_000
        assertFalse(b.active)
        now += 10_000
        assertTrue(b.active)
    }

    @Test fun `with the battery off exactly one of them says so`() {
        val t = Two().apply { aHears = true; run(60); aHears = false; run(3600) }
        assertTrue(t.a.active && !t.b.active)
        // Neither quiet: it may come back to either.
        assertTrue(!t.a.onPeer && !t.b.onPeer)
        val fresh = Two().apply { run(3600) }
        assertEquals(1, listOf(fresh.a.active, fresh.b.active).count { it })
    }

    @Test fun `servers that lose each other keep their battery`() {
        val t = Two().apply { aHears = true; run(60); cut = true; run(600) }
        assertTrue(t.a.active)
        assertTrue(t.b.active && !t.b.lastHere)
        t.apply { cut = false; run(15) }
        assertTrue(t.a.active && !t.b.active)
    }
}
