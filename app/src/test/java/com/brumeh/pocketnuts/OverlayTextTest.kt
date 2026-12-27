package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.CpuPolicy
import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.OverlayText
import com.brumeh.pocketnuts.tdp.OverlayMode
import com.brumeh.pocketnuts.tdp.OvWarn
import com.brumeh.pocketnuts.tdp.Span
import com.brumeh.pocketnuts.tdp.Readout
import com.brumeh.pocketnuts.tdp.ReadoutModel
import com.brumeh.pocketnuts.tdp.TdpRuntime
import com.brumeh.pocketnuts.tdp.TelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayTextTest {
    private val label: (Int) -> String = { id ->
        when (id) {
            R.string.ov_cut -> "cutting"
            R.string.ov_late -> "late"
            R.string.ov_auto_off -> "AutoTDP off"
            R.string.ov_charging -> "charging"
            R.string.ov_fan -> "fan"
            R.string.ov_left -> "left"
            R.string.ov_system_limit -> "mode limit"
            R.string.ov_system_limit_full -> "AyaSettings mode or heat limits"
            R.string.ov_out_of_reach -> "out of reach"
            R.string.ov_out_of_reach_full -> "Target out of reach at the profile's top clocks"
            R.string.ov_hist -> "frame times, 2 s"
            R.string.ov_holding -> "holding"
            else -> "?"
        }
    }
    private val live = TelemetrySample(
        cpuMhz = mapOf(0 to 1785), cpuCapMhz = mapOf(0 to 2016),
        gpuMhz = 680, gpuCapMhz = 1000, gpuBusy = 72,
        cpuTemp = 61.4f, gpuTemp = 58f, watts = 7.25f,
    )
    private val cpu = listOf(CpuPolicy(0, listOf(0, 1, 2, 3), "walt", 300000, 2016000, null, null, emptyList()))

    @Test fun compactIsOneLineWithTargetActionWattsAndHottest() {
        val r = TdpRuntime(fps = 59.6, autoFps = 60, autoAction = AutoAction.CUT, live = live)
        assertEquals("60/60 FPS · cutting · 7.3 W · 61°C", OverlayText.compact(r, label))
        val draining = r.copy(live = live.copy(batteryMinutes = 160))
        assertEquals("60/60 FPS · cutting · 7.3 W · 2h40 · 61°C", OverlayText.compact(draining, label))
        // Nothing known yet: just a dash.
        assertEquals("– FPS", OverlayText.compact(TdpRuntime(), label))
    }

    @Test fun fullListsEveryReading() {
        val r = TdpRuntime(fps = 45.0, low1 = 31.0, late = 3, live = live.copy(watts = null, fanRpm = 908), cpuLoad = mapOf(0 to 37))
        assertEquals(
            listOf(
                "FPS 45   1% 31   late 3",
                "Default · AutoTDP off",
                "CPU 0-3  1785/2016 MHz  37%",
                "GPU       680/1000 MHz  72%",
                "CPU 61°  GPU 58°  fan 908 rpm",
                "charging",
            ).joinToString("\n"),
            OverlayText.full(r, cpu, "Default", label),
        )
    }

    @Test fun theSystemLimitReplacesTheActionAndGetsItsOwnLine() {
        val limit = AutoTdp.SystemLimit(ClockPlan.cpuMaxPath(0), 1593, 2016)
        val r = TdpRuntime(fps = 52.0, autoFps = 60, autoAction = AutoAction.CUT, live = live, systemLimit = limit)
        assertEquals("52/60 FPS · mode limit · 7.3 W · 61°C", OverlayText.compact(r, label))
        val lines = OverlayText.full(r, cpu, "Default", label).lines()
        assertEquals("AyaSettings mode or heat limits: CPU 0-3 1593/2016 MHz", lines[2])
    }

    @Test fun anUnreachableTargetReplacesTheActionUnlessTheModeLimits() {
        val r = TdpRuntime(fps = 41.0, autoFps = 60, autoAction = AutoAction.HOLDING, live = live, outOfReach = true)
        assertEquals("41/60 FPS · out of reach · 7.3 W · 61°C", OverlayText.compact(r, label))
        assertEquals("Target out of reach at the profile's top clocks", OverlayText.full(r, cpu, "Default", label).lines()[2])
        val limited = r.copy(systemLimit = AutoTdp.SystemLimit(ClockPlan.cpuMaxPath(0), 1593, 2016))
        assertEquals("41/60 FPS · mode limit · 7.3 W · 61°C", OverlayText.compact(limited, label))
    }

    @Test fun showsThePowerLimitAndPlayTime() {
        val r = TdpRuntime(fps = 60.0, autoFps = 60, autoAction = AutoAction.CUT, live = live, powerLimit = 9, playedMs = 75 * 60_000L)
        assertEquals("60/60 FPS · cutting · 7.3/9 W · 61°C", OverlayText.compact(r, label))
        val lines = OverlayText.full(r, cpu, "Default", label).lines()
        assertEquals("Default · AutoTDP: cutting · 1h15", lines[1])
        assertEquals("7.3/9 W", lines.last())
    }

    @Test fun anUnreadLimitLeavesTheClockAlone() {
        // Konkr Pocket Advance without root: scaling_max_freq reads nothing (0 here), the GPU limit is unknown.
        val kpa = live.copy(cpuMhz = mapOf(0 to 1175), cpuCapMhz = mapOf(0 to 0), gpuCapMhz = null)
        val r = TdpRuntime(fps = 60.0, autoFps = 60, autoAction = AutoAction.CUT, live = kpa, cpuLoad = mapOf(0 to 37))
        val text = OverlayText.full(r, cpu, "Default", label).lines()
        assertEquals("CPU 0-3  1175      MHz  37%", text[2])
        assertEquals("GPU       680      MHz  72%", text[3])
        // A missing entry reads the same as 0.
        assertEquals(text, OverlayText.full(r.copy(live = kpa.copy(cpuCapMhz = emptyMap())), cpu, "Default", label).lines())
        val full = ReadoutModel.build(r, OverlayMode.FULL, cpu, "Default", label)
        assertEquals(listOf("CPU 0-3", "1175", "", "37%"), full.right[0].spans.map { it.text })
        assertEquals(listOf("GPU", "680", "", "72%"), full.right[1].spans.map { it.text })
        for (mode in OverlayMode.entries) {
            val all = ReadoutModel.build(r, mode, cpu, "Default", label).text() + OverlayText.compact(r, label)
            all.forEach { assertTrue("$mode: $it", "/0" !in it.replace(" ", "")) }
        }
        // A readable limit: as before.
        assertEquals("/2016", com.brumeh.pocketnuts.tdp.capPart(2016))
        assertEquals(" / 1000", com.brumeh.pocketnuts.tdp.capPart(1000, " / "))
        assertEquals("", com.brumeh.pocketnuts.tdp.capPart(null, " / "))
    }

    @Test fun theLiveCardTakesTheLimitAsText() {
        // Every language: the limit is one argument, so an unread one leaves "1175 MHz".
        for (dir in listOf("values", "values-pt", "values-es")) {
            val xml = java.io.File("src/main/res/$dir/strings.xml").readText()
            fun line(name: String) = xml.lines().single { "name=\"$name\"" in it }
            assertTrue(dir, "%2\$d%3\$s MHz</string>" in line("tdp_live_cpu"))
            assertTrue(dir, "%1\$d%2\$s MHz" in line("tdp_live_gpu"))
        }
    }

    private fun Readout.text(): List<String> = (left + right + listOfNotNull(footer)).map { l -> l.spans.joinToString("") { if (it.kind == Span.Kind.RULE) "|" else it.text } }

    @Test fun miniIsTheFpsAndADotOnlyWhenSomethingHoldsTheGame() {
        val r = TdpRuntime(fps = 58.4, autoFps = 60, autoAction = AutoAction.HOLDING, live = live)
        assertEquals(listOf("58"), ReadoutModel.build(r, OverlayMode.MINI, cpu, "Default", label).text())
        val limited = ReadoutModel.build(r.copy(systemLimit = AutoTdp.SystemLimit(ClockPlan.cpuMaxPath(0), 1593, 2016)), OverlayMode.MINI, cpu, "Default", label)
        assertEquals(listOf("58●"), limited.text())
        assertEquals(OvWarn.SYSTEM, limited.left[0].spans.last().warn)
        assertEquals(OvWarn.REACH, ReadoutModel.build(r.copy(outOfReach = true), OverlayMode.MINI, cpu, "Default", label).left[0].spans.last().warn)
        assertEquals(listOf("–"), ReadoutModel.build(TdpRuntime(), OverlayMode.MINI, cpu, "Default", label).text())
    }

    @Test fun compactIsGroupsWithTheGlyphOrTheWarning() {
        val r = TdpRuntime(fps = 58.0, autoFps = 60, autoAction = AutoAction.CUT, live = live)
        assertEquals(listOf("58/60|▼|7.3W|61°"), ReadoutModel.build(r, OverlayMode.COMPACT, cpu, "Default", label).text())
        assertEquals(listOf("47/60|●out of reach|7.3W|61°"), ReadoutModel.build(r.copy(fps = 47.0, outOfReach = true), OverlayMode.COMPACT, cpu, "Default", label).text())
        // Without AutoTDP no target and no glyph; charging (no watts) leaves them out.
        assertEquals(listOf("58|61°"), ReadoutModel.build(TdpRuntime(fps = 58.0, live = live.copy(watts = null)), OverlayMode.COMPACT, cpu, "Default", label).text())
    }

    @Test fun theTargetShowsOnlyWhileAutoTdpActs() {
        val menu = TdpRuntime(fps = 121.0, autoFps = 60, autoAction = AutoAction.WAITING, live = live)
        assertEquals(listOf("121|‖|7.3W|61°"), ReadoutModel.build(menu, OverlayMode.COMPACT, cpu, "Default", label).text())
        assertEquals("121 FPS", ReadoutModel.build(menu, OverlayMode.FULL, cpu, "Default", label).left[0].spans.joinToString("") { it.text })
        assertEquals(listOf("58/60|=|7.3W|61°"), ReadoutModel.build(menu.copy(fps = 58.0, autoAction = AutoAction.HOLDING), OverlayMode.COMPACT, cpu, "Default", label).text())
    }

    @Test fun theHistogramWaitsForEnoughFrames() {
        val r = TdpRuntime(fps = 58.0, live = live, hist = listOf(0, 12, 0, 3, 0, 0, 0))
        assertTrue(ReadoutModel.build(r, OverlayMode.FULL, cpu, "Default", label).left.none { it.hist != null })
        assertTrue(ReadoutModel.build(r.copy(hist = listOf(0, 17, 0, 3, 0, 0, 0)), OverlayMode.FULL, cpu, "Default", label).left.any { it.hist != null })
    }

    @Test fun fullHasTwoColumnsTheHistogramAndTheWarningLine() {
        val r = TdpRuntime(fps = 58.0, autoFps = 60, low1 = 52.0, late = 3, autoAction = AutoAction.HOLDING, live = live, cpuLoad = mapOf(0 to 43), hist = listOf(0, 110, 0, 6, 4, 0, 0), outOfReach = true)
        val f = ReadoutModel.build(r, OverlayMode.FULL, cpu, "Genshin", label)
        assertEquals(listOf(0, 110, 0, 6, 4, 0, 0), f.left[2].hist)
        assertEquals(3, f.left[2].slowFrom)
        assertEquals(listOf("58 / 60 FPS", "1% 52 · late 3", "", "frame times, 2 s", "Genshin · holding"), f.left.map { l -> l.spans.joinToString("") { it.text } })
        assertEquals("CPU 0-3 1785 /2016 43%", f.right[0].spans.joinToString(" ") { it.text })
        assertTrue(f.right[0].grid && f.right[0].spans[1].end && f.right[0].spans[3].end)
        assertEquals("● Target out of reach at the profile's top clocks", f.footer!!.spans.joinToString("") { it.text })
    }
}

