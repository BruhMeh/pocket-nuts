package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.FanDriver
import com.brumeh.pocketnuts.tdp.FanMode
import com.brumeh.pocketnuts.tdp.FanPlan
import com.brumeh.pocketnuts.tdp.FanState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FanPlanTest {
    // The Pocket ACE's own Custom curve.
    private val user = "5,50|15,65|25,75|35,85|60,90|100,95"
    private val quiet = FanPlan.curve(FanMode.QUIET)!!

    @Test
    fun curvesRiseWithTemperatureAndEndAtFullSpeed() {
        for (mode in FanMode.entries - FanMode.AYANEO) {
            for (speed in listOf(0, 30, 100)) {
                val pairs = FanPlan.curve(mode, speed)!!.split('|').map { p -> p.split(',').map(String::toInt) }
                assertTrue(mode.name, pairs.zipWithNext().all { (a, b) -> b[0] >= a[0] && b[1] > a[1] })
                assertEquals(mode.name, 100, pairs.last()[0])
            }
        }
        assertNull(FanPlan.curve(FanMode.AYANEO))
    }

    @Test
    fun takesOverAndHandsTheUsersCurveBack() {
        val (held, write) = FanPlan.step(FanState(), user, quiet)
        assertEquals(FanState(user, quiet), held)
        assertEquals(FanPlan.Write(quiet), write)
        // Next cycle: already in place, nothing to write.
        assertEquals(held to null, FanPlan.step(held, quiet, quiet))
        // AYANEO for the next game: the user's curve goes back.
        assertEquals(FanState() to FanPlan.Write(user), FanPlan.step(held, quiet, null))
        assertEquals(FanPlan.Write(user), FanPlan.release(held))
        assertNull(FanPlan.release(FanState()))
    }

    @Test
    fun noFileBeforeMeansRemoveItAfter() {
        val (held, _) = FanPlan.step(FanState(), null, quiet)
        assertEquals(FanPlan.Write(null), FanPlan.release(held))
        assertEquals("rm -f /sdcard/.aya/aya_fan_mode_config_v5.conf", FanPlan.writeScript(FanDriver.HOME, FanPlan.Write(null)))
    }

    @Test
    fun aCurveEditedInAyaSettingsBecomesTheUsers() {
        val held = FanState(user, quiet)
        val edited = "20,40|100,90"
        val (next, write) = FanPlan.step(held, edited, quiet)
        assertEquals(FanState(edited, quiet), next)
        assertEquals(FanPlan.Write(quiet), write)
    }

    @Test
    fun autoSpeedsUpFastAndSlowsDownInSteps() {
        assertEquals(30, FanPlan.autoSpeed(30, null))
        assertEquals(30, FanPlan.autoSpeed(30, 72f)) // dead band under the target
        assertEquals(35, FanPlan.autoSpeed(30, 76f)) // at least one step up
        assertEquals(50, FanPlan.autoSpeed(30, 90f)) // capped at four steps
        assertEquals(25, FanPlan.autoSpeed(30, 60f))
        assertEquals(0, FanPlan.autoSpeed(0, 40f))
        assertEquals(100, FanPlan.autoSpeed(95, 99f))
    }

    @Test
    fun theLauncherDrivesTheFanOnlyWithAyaWindowDisabled() {
        assertEquals(FanDriver.AYAWINDOW, FanPlan.driver { true })
        assertEquals(FanDriver.HOME, FanPlan.driver { it == "com.ayaneo.home" }) // Pocket DS
        assertNull(FanPlan.driver { false })
    }

    @Test
    fun readsTheCurveAndAyaWindowsMode() {
        val out = "fg|x\nfan|$user\nfanmode|4\n"
        assertEquals(FanPlan.Read(user, 4), FanPlan.parse(out))
        assertEquals(FanPlan.Read(null, null), FanPlan.parse("fan|-\n"))
        assertNull(FanPlan.parse("fg|x\n"))
    }
}
