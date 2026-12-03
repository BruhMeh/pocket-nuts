package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.AutoState
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.Domain
import com.brumeh.pocketnuts.tdp.FrameSample
import com.brumeh.pocketnuts.tdp.SessionStats
import com.brumeh.pocketnuts.tdp.TelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionStatsTest {
    private val prime = ClockPlan.cpuMaxPath(7)
    private val domains = listOf(
        Domain(prime, listOf("2956800", "2841600")),
        Domain(ClockPlan.GPU_MAX_FREQ, listOf("680000000", "615000000"), isGpu = true),
    )
    private val live = TelemetrySample(
        cpuMhz = mapOf(7 to 2956), cpuCapMhz = mapOf(7 to 2956), gpuMhz = 615, gpuCapMhz = 680,
        cpuTemp = 88f, gpuTemp = 70f, skinTemp = 60f, watts = 8f, fanRpm = 5000,
    )

    /** A line as the recorder writes it: [AutoTdp.traceLine] behind the elapsed time. */
    private fun cycle(at: Double, fps: Double, frames: Int, late: Int, next: AutoState?, watts: Float? = 8f): String =
        "trace at=$at " + AutoTdp.traceLine(
            domains, AutoState(), next, 60, FrameSample(fps, frames, late, 50.0),
            mapOf(prime to 80, ClockPlan.GPU_MAX_FREQ to 40), false, live.copy(watts = watts),
        ).removePrefix("trace ")

    @Test fun summarisesARecordedSession() {
        val text = listOf(
            "# Pocket Nuts session v1",
            "# game=com.droiddeck.launcher governor=performance",
            cycle(0.0, 2.0, 4, 0, AutoState(action = AutoAction.WAITING)), // menu: not a render cycle
            cycle(2.2, 62.5, 137, 0, AutoState(action = AutoAction.CUT)),
            cycle(4.4, 55.0, 121, 9, AutoState(action = AutoAction.RAISED), watts = null),
            cycle(66.6, 60.0, 132, 1, AutoState(action = AutoAction.HOLDING), watts = 10f),
        ).joinToString("\n")
        val s = SessionStats.of(text)
        assertEquals("com.droiddeck.launcher", s.game)
        assertEquals(66, s.seconds)
        assertEquals(3, s.renderCycles)
        assertEquals((62.5 + 55.0 + 60.0) / 3, s.avgFps!!, 0.01)
        assertEquals(1, s.missed) // 55 FPS is under 96% of 60
        assertEquals(10, s.late)
        assertEquals((8.0 + 8.0 + 10.0) / 3, s.avgWatts!!, 0.01) // the charger cycle has no draw
        assertEquals(88.0, s.maxTemp!!, 0.01)
    }

    @Test fun withoutAutoTdpThereIsNoTargetToMiss() {
        val s = SessionStats.of(cycle(2.2, 40.0, 88, 3, next = null))
        assertNull(s.missed)
        assertEquals(40.0, s.avgFps!!, 0.01)
    }
}
