package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AutoStyle
import com.brumeh.pocketnuts.tdp.Automation
import com.brumeh.pocketnuts.tdp.AutomationCommand
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.FanMode
import com.brumeh.pocketnuts.tdp.OverlayMode
import com.brumeh.pocketnuts.tdp.TdpSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutomationTest {
    private fun parse(vararg kv: Pair<String, String>) = Automation.parse(kv.toMap()::get)

    @Test
    fun parsesWhatItKnowsAndDropsTheRest() {
        assertEquals(
            AutomationCommand(control = true, overlay = OverlayMode.FULL, profile = "org.ppsspp.ppsspp", fps = 60, style = AutoStyle.AGGRESSIVE, fan = FanMode.QUIET),
            parse("control" to "true", "overlay" to "full", "profile" to "org.ppsspp.ppsspp", "fps" to "60", "mode" to "Aggressive", "fan" to "quiet"),
        )
        val bad = parse("control" to "yes", "overlay" to "big", "profile" to "../x", "fps" to "5000", "mode" to "turbo", "fan" to "max")
        assertEquals(AutomationCommand(), bad)
        assertEquals(0, parse("fps" to "0").fps)
    }

    @Test
    fun changesOnlyWhatTheCommandNames() {
        val game = ClockCaps(cpu = mapOf(7 to 2131200), autoFps = 60)
        val s = TdpSettings(games = mapOf("org.ppsspp.ppsspp" to game))
        val next = Automation.apply(s, AutomationCommand(profile = "org.ppsspp.ppsspp", fps = 0, style = AutoStyle.CONSERVATIVE))
        assertEquals(game.copy(autoFps = null, autoStyle = AutoStyle.CONSERVATIVE), next.games["org.ppsspp.ppsspp"])
        assertEquals(s.default, next.default)
        // A new profile starts from the default one; no profile means the default one.
        val withDefault = s.copy(default = ClockCaps(refreshHz = 60))
        assertEquals(ClockCaps(refreshHz = 60, fan = FanMode.AUTO), Automation.apply(withDefault, AutomationCommand(profile = "com.new", fan = FanMode.AUTO)).games["com.new"])
        assertEquals(FanMode.COOL, Automation.apply(s, AutomationCommand(fan = FanMode.COOL)).default.fan)
        assertEquals(true, Automation.apply(s, AutomationCommand(control = true)).enabled)
        assertNull(Automation.apply(s, AutomationCommand(control = true)).games["com.new"])
    }
}
