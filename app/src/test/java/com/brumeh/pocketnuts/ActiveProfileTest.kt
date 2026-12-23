package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.ClockPlan.Active
import org.junit.Assert.assertEquals
import org.junit.Test

class ActiveProfileTest {
    private val own = "com.brumeh.pocketnuts"
    private val home = "com.ayaneo.home"
    private val frontend = "com.magneticchen.daijishou"
    private val game = "dev.eden.eden_emulator.nightly"
    private val browser = "org.mozilla.firefox"
    private val launchers = setOf(home, frontend)
    private val quiet = { p: String -> ClockPlan.quiet(p, own) { it in launchers } }

    private fun active(front: List<String>, profiles: Set<String>, pcKey: String? = null) =
        ClockPlan.active(front, pcKey, profiles, quiet)

    @Test fun aGameWithoutAProfileGetsDefaultNotTheHomesOnTheOtherScreen() {
        // Pocket DS: AYANEO's home focused below, the game on top.
        assertEquals(Active(game, null), active(listOf(home, game), setOf(home)))
    }

    @Test fun aGameWithoutAProfileGetsDefaultNotHinges() {
        for (hinge in listOf("com.brumeh.pockethinge", "com.brumeh.pockethinge.debug")) {
            assertEquals(Active(game, null), active(listOf(hinge, game), setOf(hinge)))
        }
    }

    @Test fun ourOwnAppCountsOnlyAloneWhicheverBuildRuns() {
        for (nuts in listOf(own, "$own.debug")) {
            assertEquals(Active(game, null), active(listOf(nuts, game), setOf(nuts)))
            assertEquals(Active(nuts, nuts), active(listOf(nuts), setOf(nuts)))
        }
        // The debug build running, the release one in front.
        assertEquals(Active(game, null), ClockPlan.active(listOf(own, game), null, setOf(own)) { ClockPlan.quiet(it, "$own.debug") { false } })
    }

    @Test fun onlyTheHomeInFrontKeepsItsProfile() {
        assertEquals(Active(home, home), active(listOf(home), setOf(home)))
        assertEquals(Active(home, null), active(listOf(home), emptySet()))
        // Both DS screens on launchers: the first with a profile.
        assertEquals(Active(frontend, frontend), active(listOf(home, frontend), setOf(frontend)))
    }

    @Test fun aGameInPipWinsOverTheLauncher() {
        // DMG, Android 13: Home pressed over a game in picture-in-picture.
        val out = """
            fg|      topResumedActivity=ActivityRecord{1cdc27b u0 ginlemon.flowerfree/ginlemon.flower.HomeScreen} t431}
            pip|  * Task{5a1c2e0 #432 type=standard A=10225:dev.eden.eden_emulator.nightly U=0 visible=true visibleRequested=true mode=pinned translucent=false sz=1}
            pip|    * Hist  #0: ActivityRecord{7d3f1aa u0 dev.eden.eden_emulator.nightly/org.yuzu.yuzu_emu.activities.EmulationActivity} t432}
            pip|  * Task{4ed0e2a #431 type=home U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
            pip|    * Hist  #0: ActivityRecord{1cdc27b u0 ginlemon.flowerfree/ginlemon.flower.HomeScreen} t431}
        """.trimIndent()
        val front = ClockPlan.inFront(out) + ClockPlan.inPip(out)
        assertEquals(listOf("ginlemon.flowerfree", game), front)
        val q = { p: String -> ClockPlan.quiet(p, own) { it == "ginlemon.flowerfree" } }
        assertEquals(Active(game, game), ClockPlan.active(front, null, setOf(game), q))
        assertEquals(Active(game, null), ClockPlan.active(front, null, setOf("ginlemon.flowerfree"), q))
    }

    @Test fun readsPipOnAndroid11() {
        val out = """
            pip|    * Task{ec7d1a1 #41 visible=true type=standard mode=pinned translucent=false A=10143:$game U=0 StackId=41 sz=1}
            pip|      * Hist #0: ActivityRecord{2b1e9c0 u0 $game/org.yuzu.yuzu_emu.activities.EmulationActivity t41}
        """.trimIndent()
        assertEquals(listOf(game), ClockPlan.inPip(out))
    }

    @Test fun aClosedOrHiddenPinnedTaskIsNotInFront() {
        // The refresh hold ends once the game is on neither screen: a hidden pinned task does not count.
        val out = """
            pip|  * Task{5a1c2e0 #432 type=standard A=10225:$game U=0 visible=false visibleRequested=false mode=pinned translucent=false sz=1}
            pip|    * Hist  #0: ActivityRecord{7d3f1aa u0 $game/org.yuzu.yuzu_emu.activities.EmulationActivity} t432}
        """.trimIndent()
        assertEquals(emptyList<String>(), ClockPlan.inPip(out))
        assertEquals(emptyList<String>(), ClockPlan.inPip("fg|x\n"))
        assertEquals(Active(home, null), active(listOf(home), setOf(game)))
    }

    @Test fun aNormalAppFocusedBelowAGame() {
        assertEquals(Active(game, game), active(listOf(browser, game), setOf(game)))
        assertEquals(Active(browser, browser), active(listOf(browser, game), setOf(browser, game)))
        assertEquals(Active(browser, null), active(listOf(browser, game), emptySet()))
    }

    @Test fun focusSwappedBetweenTheScreensKeepsTheGame() {
        val both = setOf(game, home)
        assertEquals(Active(game, game), active(listOf(game, home), both))
        assertEquals(Active(game, game), active(listOf(home, game), both))
        assertEquals(Active(game, null), active(listOf(game, home), setOf(home)))
        assertEquals(Active(game, null), active(listOf(home, game), setOf(home)))
    }

    @Test fun aPcGameKeepsItsOwnKey() {
        val host = "app.gamenative"
        val exe = "$host/Hades.exe"
        assertEquals(Active(exe, exe), active(listOf(host, home), setOf(exe, host, home), exe))
        assertEquals(Active(host, host), active(listOf(host, home), setOf(host), exe))
        // No profile: the game's key still names the frames, /live and the session.
        assertEquals(Active(exe, null), active(listOf(host, home), setOf(home), exe))
    }

    @Test fun aPcGameAboveHingeIsProbedAndKeepsItsKey() {
        // DS: Hinge's panel focused below, GameNative on top with a profile on the game's own key.
        val hinge = "com.brumeh.pockethinge"
        val host = "app.gamenative"
        val exe = "$host/Hades.exe"
        assertEquals(host, ClockPlan.followed(listOf(hinge, host), null, quiet))
        assertEquals(Active(exe, exe), active(listOf(hinge, host), setOf(exe, hinge), exe))
        // Nothing but quiet apps: the focused one.
        assertEquals(hinge, ClockPlan.followed(listOf(hinge, home), null, quiet))
    }

    @Test fun aFrontendRunningAPcGameIsNeverQuiet() {
        // The frontend declares HOME but runs the game in its own package.
        val exe = "$frontend/Hades.exe"
        assertEquals(frontend, ClockPlan.followed(listOf(home, frontend), frontend, quiet))
        assertEquals(Active(exe, null), active(listOf(home, frontend), setOf(home), exe))
        assertEquals(Active(exe, exe), active(listOf(home, frontend), setOf(home, exe), exe))
    }
}
