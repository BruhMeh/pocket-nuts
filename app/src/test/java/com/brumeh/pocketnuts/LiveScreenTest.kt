package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.BottomScreen
import com.brumeh.pocketnuts.tdp.FpsHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScreenTest {
    private val own = "com.brumeh.pocketnuts"

    // Shape of `dumpsys window windows` on the Pocket DS (fw 01.00_20261104), top window first, trimmed.
    private fun dump(vararg windows: Triple<String, Int, Int>) = "WINDOW MANAGER WINDOWS (dumpsys window windows)\n" +
        windows.mapIndexed { i, (pkg, display, uid) ->
            """
              Window #$i Window{${100 + i} u0 $pkg/.Some}:
                mDisplayId=$display rootTaskId=1 mSession=Session{1 2:3} mClient=android.os.BinderProxy@1
                mOwnerUid=$uid showForAllUsers=false package=$pkg appop=NONE
            """.trimIndent()
        }.joinToString("\n")

    @Test fun onlyAyaneoAndTheSystemOnTheBottomLeavesItFree() {
        val d = dump(
            Triple("com.android.systemui", 2, 10050), // NavigationBar2
            Triple(own, 2, 10112),
            Triple("com.ayaneo.home", 2, 1000),
            Triple("com.ayaneo.gamewindow", 2, 1000), // SecondaryLauncherActivity
            Triple("org.ppsspp.ppsspp", 0, 10200), // the game, on the top screen
        )
        val w = BottomScreen.windows(d, 2)
        assertEquals(listOf("com.android.systemui", own, "com.ayaneo.home", "com.ayaneo.gamewindow"), w.map { it.pkg })
        assertFalse(BottomScreen.taken(w, own))
        assertFalse(BottomScreen.coveredByAyaneo(w, own))
    }

    @Test fun anEmulatorsBottomWindowTakesTheScreen() {
        // melonDS' bottom window sat under AYANEO's overlay, so the window list is what tells.
        val w = BottomScreen.windows(dump(Triple("com.ayaneo.home", 2, 1000), Triple("me.magnum.melondualds", 2, 10230)), 2)
        assertTrue(BottomScreen.taken(w, own))
    }

    @Test fun ayaneoAboveOursMeansAddingOursAgain() {
        val w = BottomScreen.windows(dump(Triple("com.ayaneo.home", 2, 1000), Triple(own, 2, 10112)), 2)
        assertTrue(BottomScreen.coveredByAyaneo(w, own))
    }

    @Test fun theHistoryKeepsTwoMinutesOfOneGame() {
        val h = FpsHistory()
        repeat(70) { h.add("game", 50.0 + it % 10, if (it == 69) AutoAction.CUT else AutoAction.HOLDING) }
        assertEquals(FpsHistory.SIZE, h.samples.size)
        assertEquals(AutoAction.CUT, h.samples.last().action)
        // Another game starts over.
        h.add("other", 30.0, null)
        assertEquals(1, h.samples.size)
        // No FPS read this cycle (menu, loading): nothing added.
        h.add("other", null, null)
        assertEquals(1, h.samples.size)
    }
}
