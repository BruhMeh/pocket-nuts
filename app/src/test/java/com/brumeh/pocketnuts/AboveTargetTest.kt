package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AboveWatch
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.KeyedWindow
import com.brumeh.pocketnuts.tdp.LastAbove
import com.brumeh.pocketnuts.tdp.aboveStillApplies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The notice for a game drawing at the screen's rate far above its AutoTDP target. */
class AboveTargetTest {
    /** Each cycle's (FPS, target) through the window as the service feeds it; the cycles where the notice shows. */
    private fun shown(cycles: List<Pair<Double, Int>>, hz: Double): List<Int> {
        val w = KeyedWindow<Double?>(AutoTdp.REACH_WINDOW)
        return cycles.mapIndexedNotNull { i, (fps, target) ->
            i.takeIf { AutoTdp.shownAboveTarget(w.add("game", fps.takeIf { AutoTdp.aboveTarget(it, target, hz) })) != null }
        }
    }

    @Test fun theDsTraceShowsItOnceThirteenCyclesIntoTheFirstRun() {
        // The shape of the Pocket DS trace (PokeDaisy, 120 Hz, target 60): 20 cycles at 120, a stretch at 13 to 60,
        // a second run of 12 cycles at 120, then target 120.
        val cycles = List(20) { 120.0 + it % 3 to 60 } + List(64) { (if (it % 2 == 0) 13.0 else 60.0) to 60 } +
            List(12) { 120.5 to 60 } + List(16) { 120.0 to 120 }
        val at = shown(cycles, 120.0)
        assertEquals(12, at.first())
        // Held while the window still has 13 such cycles, then gone; never in the 12-cycle run or at target 120.
        assertTrue(at.all { it < 23 })
    }

    @Test fun anEmulatorMenuOnAFasterScreenNeverShowsIt() {
        // ARMSX2's menu at 60 over a 30 FPS game, held a long time on a 120 Hz screen.
        assertEquals(emptyList<Int>(), shown(List(40) { 60.0 to 30 }, 120.0))
        // A short menu on a 60 Hz screen ends before 13 cycles.
        assertEquals(emptyList<Int>(), shown(List(10) { 60.0 to 30 } + List(10) { 30.0 to 30 }, 60.0))
        // Accepted: the same menu held over 30 s on a 60 Hz screen does show it.
        assertEquals(12, shown(List(15) { 60.0 to 30 }, 60.0).first())
    }

    @Test fun theFpsShownIsTheMedianRounded() {
        assertEquals(120, AutoTdp.shownAboveTarget(List(13) { 119.6 + it * 0.05 }))
        assertNull(AutoTdp.shownAboveTarget(List(12) { 120.0 } + listOf(null, null, null)))
    }

    @Test fun theChoices() {
        // Pocket DS: 60 Hz and 120 FPS.
        assertEquals(60 to 120, AutoTdp.aboveChoices(60, 120.0, listOf(60, 120), 120))
        // A 60 Hz-only screen, target 30: no rate fits under 39, one button.
        assertEquals(null to 60, AutoTdp.aboveChoices(30, 60.0, listOf(60), 60))
        // 60/90/120 with target 45: 60 is over 58.5.
        assertEquals(null to 120, AutoTdp.aboveChoices(45, 120.0, listOf(60, 90, 120), 120))
        // Never a target above the screen's top rate.
        assertEquals(165, AutoTdp.aboveChoices(60, 180.0, listOf(60, 120, 165), 165).second)
    }

    @Test fun eitherChangeTakesItAway() {
        val a = LastAbove("PokeDaisy", "com.pokedaisy.app", 120, 60, 120, 0)
        assertTrue(aboveStillApplies(a, ClockCaps(autoFps = 60)))
        assertFalse(aboveStillApplies(a, ClockCaps(autoFps = 60, refreshHz = 60)))
        assertFalse(aboveStillApplies(a, ClockCaps(autoFps = 120)))
        assertFalse(aboveStillApplies(a, ClockCaps(autoFps = null)))
    }

    /** The DS trace's first run (120 FPS, target 60, 120 Hz) through the cycle, then a choice; the notice afterwards. */
    private fun afterChoice(target: Int, refreshHz: Int?, fps: Double, hz: Double): List<Boolean> {
        val w = AboveWatch()
        repeat(20) { w.cycle("game", 120.0, 60, null, 120.0, it.toLong()) { "PokeDaisy" } }
        val stored = w.last!!
        assertEquals(60, stored.target)
        val caps = ClockCaps(autoFps = target, refreshHz = refreshHz)
        return List(20) { i ->
            assertNull("a new record after the choice, cycle $i", w.cycle("game", fps, target, refreshHz, hz, 100L + i) { "PokeDaisy" })
            w.last?.let { aboveStillApplies(it, caps) } == true
        }
    }

    @Test fun theScreenChoiceHidesTheNoticeAtOnce() {
        assertEquals(List(20) { false }, afterChoice(target = 60, refreshHz = 60, fps = 60.0, hz = 60.0))
    }

    @Test fun theTargetChoiceHidesTheNoticeAtOnce() {
        assertEquals(List(20) { false }, afterChoice(target = 120, refreshHz = null, fps = 120.0, hz = 120.0))
    }

    @Test fun aScreenRateFlipDuringPlayKeepsTheCount() {
        // The measured rate flips (picture-in-picture on the DS) while the profile's settings stay: still counted.
        val w = AboveWatch()
        val shown = (0 until 15).map { i -> w.cycle("game", if (i == 7) 60.0 else 120.0, 60, null, if (i == 7) 60.0 else 120.0, i.toLong()) { "g" } != null }
        assertEquals(listOf(13, 14), shown.indices.filter { shown[it] })
    }

    @Test fun aFullWindowWithoutTheCaseClearsTheRecord() {
        val w = AboveWatch()
        repeat(15) { w.cycle("game", 120.0, 60, null, 120.0, 0) { "g" } }
        repeat(14) { w.cycle("game", 60.0, 60, 60, 60.0, 0) { "g" } }
        assertTrue(w.last != null)
        w.cycle("game", 60.0, 60, 60, 60.0, 0) { "g" }
        assertNull(w.last)
    }

}
