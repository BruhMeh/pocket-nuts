package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.CpuPolicy
import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.OverlayText
import com.brumeh.pocketnuts.tdp.TdpRuntime
import com.brumeh.pocketnuts.tdp.TelemetrySample
import org.junit.Assert.assertEquals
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
}
