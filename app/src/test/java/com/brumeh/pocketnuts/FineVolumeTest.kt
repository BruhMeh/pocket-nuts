package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.FineVolume
import com.brumeh.pocketnuts.tdp.FineVolume.Missing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FineVolumeTest {
    // A plain curve: 2 dB per step under index 15 (0 dB).
    private val db: (Int) -> Float = { i -> (i - 15) * 2f }

    @Test fun aPressMovesOneSubStepAndTheSystemOnlyOnWholeSteps() {
        // 4 sub-steps, sitting on system step 5 (pos 20). The wheel goes up 4 times.
        val positions = (1..4).runningFold(20) { p, _ -> FineVolume.move(p, 4, 1, 15) }
        assertEquals(listOf(20, 21, 22, 23, 24), positions)
        assertEquals(listOf(5, 6, 6, 6, 6), positions.map { FineVolume.index(it, 4) })
        // Never past the ends.
        assertEquals(60, FineVolume.move(60, 4, 1, 15))
        assertEquals(0, FineVolume.move(0, 4, -1, 15))
    }

    @Test fun accessibilityListKeepsTheOtherServices() {
        val svc = "com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService"
        assertEquals(svc, FineVolume.services("null", svc, on = true))
        assertEquals("a/.A:$svc", FineVolume.services("a/.A", svc, on = true))
        assertEquals("a/.A:$svc", FineVolume.services("a/.A:$svc", svc, on = true))
        assertEquals("a/.A", FineVolume.services("a/.A:$svc", svc, on = false))
        assertEquals("", FineVolume.services(svc, svc, on = false))
    }

    @Test fun serviceGoesBackOnlyAfterAForceStop() {
        val svc = "com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService"
        fun missing(steps: Int = 3, connected: Boolean = true, forceStopped: Boolean = true, list: String? = "a/.A") =
            FineVolume.missing(steps, connected, forceStopped, list, svc)
        assertEquals(Missing.PUT_BACK, missing())
        assertEquals(Missing.PUT_BACK, missing(list = null)) // It was the only one.
        assertEquals(Missing.NO, missing(steps = 0)) // Standard.
        assertEquals(Missing.NO, missing(connected = false)) // Off by hand, then force-stopped.
        assertEquals(Missing.BY_HAND, missing(forceStopped = false)) // Off by hand while the crashed app was not running.
        assertEquals(Missing.NO, missing(list = "a/.A:$svc"))
    }

    @Test fun gainFillsTheGapBelowEachStep() {
        assertEquals(0f, FineVolume.gainDb(20, 4, db), 1e-6f) // exactly on step 5
        // Even dB steps: 1/4, 2/4, 3/4 of the way from step 5 to 6 (2 dB apart), system at 6.
        assertEquals(-1.5f, FineVolume.gainDb(21, 4, db), 1e-6f)
        assertEquals(-1.0f, FineVolume.gainDb(22, 4, db), 1e-6f)
        assertEquals(-0.5f, FineVolume.gainDb(23, 4, db), 1e-6f)
        // Under step 1 the 1 to 2 size is used; silence stays silence.
        assertEquals(-1.5f, FineVolume.gainDb(1, 4, db), 1e-6f)
        assertEquals(0f, FineVolume.gainDb(0, 4, db), 1e-6f)
    }

    /**
     * The press and the receiver as FineVolume runs them, with the stream and its change broadcasts. [ayaneo] is the
     * Konkr Pocket Advance's own key service: one whole step from the value it reads, on the same press.
     */
    private class Sim(val steps: Int, val max: Int, idx: Int, val keep: (Long, Long) -> Boolean = FineVolume::keepOurs) {
        var pos = idx * steps
        var stream = idx
        private var expected = idx
        private var pressedAt = FineVolume.NO_PRESS
        private val inbox = ArrayDeque<Int>()

        private fun write(v: Int) { if (v != stream) { stream = v; inbox.addLast(v) } }
        fun ayaneo(delta: Int) = write((stream + delta).coerceIn(0, max))

        /** [ok] false: no helper, a call, gain not written; the key goes to the system, which moves a whole step. */
        fun press(delta: Int, now: Long, ok: Boolean = true) {
            pressedAt = FineVolume.NO_PRESS
            if (!ok) return write((stream + delta).coerceIn(0, max))
            pos = FineVolume.move(pos, steps, delta, max)
            val idx = FineVolume.index(pos, steps)
            if (idx != stream) { expected = idx; write(idx) }
            pressedAt = now
        }

        fun deliver(now: Long) {
            while (inbox.isNotEmpty()) {
                val v = inbox.removeFirst()
                if (v == expected || stream != v) continue
                if (keep(pressedAt, now)) { expected = FineVolume.index(pos, steps); write(expected) }
                else { pos = v * steps; expected = v }
            }
        }

        /** One click, AYANEO's write landing before or after ours, the broadcasts a few ms later. */
        fun click(delta: Int, now: Long, ayaneoFirst: Boolean, ayaneoActs: Boolean = true) {
            if (ayaneoActs && ayaneoFirst) ayaneo(delta)
            press(delta, now)
            if (ayaneoActs && !ayaneoFirst) ayaneo(delta)
            deliver(now + 5)
        }
    }

    private val oldRule: (Long, Long) -> Boolean = { _, _ -> false }

    private fun slow(delta: Int, ayaneoFirst: Boolean, keep: (Long, Long) -> Boolean = FineVolume::keepOurs): List<Int> {
        val sim = Sim(steps = 2, max = 15, idx = 8, keep = keep)
        return (0 until 3).map { i -> sim.click(delta, i * 600L, ayaneoFirst); assertEquals(FineVolume.index(sim.pos, 2), sim.stream); sim.pos }
    }

    @Test fun slowClicksDownGoOneSubStepEachWhileAyaneoAlsoMovesAWholeStep() {
        for (first in listOf(true, false)) {
            assertEquals("ayaneoFirst=$first", listOf(15, 14, 13), slow(-1, first))
        }
        // The old rule adopted AYANEO's step when it landed after ours: 7, 6, 5 instead of 7.5, 7, 6.5.
        assertEquals(listOf(14, 12, 10), slow(-1, ayaneoFirst = false, keep = oldRule))
    }

    @Test fun slowClicksUpGoOneSubStepEach() {
        for (first in listOf(true, false)) {
            assertEquals("ayaneoFirst=$first", listOf(17, 18, 19), slow(1, first))
        }
        assertTrue(slow(1, ayaneoFirst = false, keep = oldRule) != listOf(17, 18, 19))
    }

    @Test fun aFastTurnCountsEveryClick() {
        for (first in listOf(true, false)) {
            val sim = Sim(steps = 3, max = 15, idx = 5)
            // 10 clicks 60 ms apart; AYANEO takes one in 300 ms (the first and the sixth).
            (0 until 10).forEach { i -> sim.click(1, i * 60L, first, ayaneoActs = i == 0 || i == 5) }
            assertEquals(25, sim.pos)
            assertEquals(FineVolume.index(25, 3), sim.stream)
        }
    }

    @Test fun someoneElsesChangeAfterTheWindowIsAdopted() {
        val sim = Sim(steps = 2, max = 15, idx = 8)
        sim.click(-1, 0, ayaneoFirst = false)
        assertEquals(15, sim.pos)
        sim.ayaneo(+3) // a slider, 700 ms later
        sim.deliver(700)
        assertEquals(22, sim.pos)
        assertEquals(11, sim.stream)
    }

    @Test fun theEndsHold() {
        for (first in listOf(true, false)) {
            val top = Sim(steps = 2, max = 15, idx = 15)
            top.click(1, 0, first)
            assertEquals(30, top.pos)
            top.click(-1, 600, first)
            assertEquals(29, top.pos)
            assertEquals(15, top.stream)

            val bottom = Sim(steps = 2, max = 15, idx = 0)
            bottom.click(-1, 0, first)
            assertEquals(0, bottom.pos)
            bottom.click(1, 600, first)
            assertEquals(1, bottom.pos)
            assertEquals(1, bottom.stream)
        }
    }

    @Test fun afterAFailedPressTheNextChangeIsAdopted() {
        val sim = Sim(steps = 2, max = 15, idx = 8)
        sim.click(1, 0, ayaneoFirst = false)
        assertEquals(17, sim.pos)
        // No helper now: the system takes the key and moves a whole step; within 500 ms of the last good press.
        sim.press(1, 200, ok = false)
        sim.deliver(205)
        assertEquals(20, sim.pos)
        assertEquals(10, sim.stream)
    }

    @Test fun theWindowIsOurLastPressPlus500Ms() {
        assertTrue(FineVolume.keepOurs(1_000, 1_000))
        assertTrue(FineVolume.keepOurs(1_000, 1_499))
        assertTrue(!FineVolume.keepOurs(1_000, 1_500))
        assertTrue(!FineVolume.keepOurs(FineVolume.NO_PRESS, 1_000))
        // A clock before the press (never on one clock): adopted.
        assertTrue(!FineVolume.keepOurs(1_000, 900))
    }

    @Test fun theServiceIsOnOnlyWhileListed() {
        val svc = "com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService"
        assertTrue(FineVolume.listed("com.ayaneo.home/.A:$svc", svc))
        // Turned off in Android's settings: the list no longer has it.
        assertFalse(FineVolume.listed("com.ayaneo.home/.A", svc))
        assertFalse(FineVolume.listed(null, svc))
        assertFalse(FineVolume.listed("", svc))
        // Every language builds the line from the name Android lists and the chip's number.
        for (dir in listOf("values", "values-pt", "values-es")) {
            val line = java.io.File("src/main/res/$dir/strings.xml").readLines().single { "name=\"vol_service_off\"" in it }
            assertTrue(dir, "“%1\$s”" in line && "%2\$d" in line)
        }
    }

}
