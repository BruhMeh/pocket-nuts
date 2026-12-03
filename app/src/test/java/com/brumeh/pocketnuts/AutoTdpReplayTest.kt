package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.AutoState
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.Domain
import com.brumeh.pocketnuts.tdp.FrameSample
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Closed-loop replay of a real play session: The Knight Witch on the Pocket ACE (DroidDeck,
 * ~23 min, AutoTDP 60 FPS), recorded with `setprop log.tag.PocketNutsTdp DEBUG`.
 *
 * Each recorded cycle gives every domain's work (load × the clock it ran at). The controller then
 * picks its own clocks; a domain loaded over [USABLE_PCT] at them drops frames. So a change to
 * [AutoTdp] is measured against the session's real load, not only against hand-written cases.
 *
 * shortcut: work is taken as linear in the clock (memory stalls make the real curve flatter), and
 * the session's temperatures do not follow the replayed clocks; record more sessions per model if
 * the numbers here and on the device start to disagree.
 */
class AutoTdpReplayTest {
    private class Load(val load: Int, val ourMhz: Int, val effMhz: Int, val curMhz: Int)

    private class Cycle(val fps: Double, val frames: Int, val late: Int, val temp: Float, val domains: Map<String, Load>)

    private fun trace(name: String): List<Cycle> =
        javaClass.getResourceAsStream("/autotdp/$name")!!.bufferedReader().readLines().map { line ->
            val kv = Regex("""(\w+)=(\S+)""").findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
            val domains = Regex("""(cpu\d+|gpu):(-?\d+):(-?\d+):(\d+):(\d+):(-?\d+):(-?\d+)""").findAll(line).associate { m ->
                val g = m.groupValues
                g[1] to Load(g[4].toInt(), g[5].toInt(), g[6].toInt(), g[7].toInt())
            }
            Cycle(kv.getValue("fps").toDouble(), kv.getValue("frames").toInt(), kv.getValue("late").toInt(), kv.getValue("t").toFloat(), domains)
        }

    /** The ACE's clock tables (kHz, GPU Hz) and the ceilings AyaSettings' mode set in the session. */
    private val aceDomains = AutoTdp.domains(
        mapOf(
            ClockPlan.cpuMaxPath(0) to "2016000",
            ClockPlan.cpuMaxPath(3) to "2803200",
            ClockPlan.cpuMaxPath(7) to "2956800",
            ClockPlan.GPU_MAX_FREQ to "1000000000",
        ),
        mapOf(
            ClockPlan.cpuMaxPath(0) to listOf(307200, 441600, 556800, 672000, 787200, 902400, 1017600, 1113600, 1228800, 1344000, 1459200, 1555200, 1670400, 1785600, 1900800, 2016000),
            ClockPlan.cpuMaxPath(3) to listOf(499200, 614400, 729600, 844800, 940800, 1056000, 1171200, 1286400, 1401600, 1536000, 1651200, 1785600, 1920000, 2054400, 2188800, 2323200, 2457600, 2592000, 2707200),
            ClockPlan.cpuMaxPath(7) to listOf(595200, 729600, 864000, 998400, 1132800, 1248000, 1363200, 1478400, 1593600, 1708800, 1843200, 1977600, 2092800, 2227200, 2342400, 2476800, 2592000, 2726400, 2841600, 2956800),
        ),
        listOf(1_000_000_000L, 860_000_000L, 827_000_000L, 794_000_000L, 746_000_000L, 719_000_000L, 680_000_000L, 615_000_000L, 550_000_000L, 475_000_000L, 401_000_000L, 348_000_000L, 295_000_000L, 220_000_000L, 124_800_000L),
    )

    private class Result(val renderCycles: Int, val missed: Int, val late: Int, val capShare: Map<String, Double>, val raises: Int) {
        override fun toString() =
            "missed=$missed/$renderCycles late=$late raises=$raises caps=" +
                capShare.entries.joinToString { (k, v) -> "${k.substringAfterLast("/policy").substringBefore('/').ifEmpty { "gpu" }}=${"%.2f".format(v)}" }
    }

    private fun replay(cycles: List<Cycle>, domains: List<Domain>, target: Int = 60): Result {
        val full = target * 1.04 // vsync-locked games report ~62.5 at 60
        var state = AutoState()
        var render = 0; var missed = 0; var late = 0; var raises = 0
        val capSum = domains.associate { it.path to 0.0 }.toMutableMap()
        for (c in cycles) {
            val caps = AutoTdp.values(domains, state)
            val util = mutableMapOf<String, Int>()
            var saturation = 0.0
            val recordedSaturated = c.domains.values.any { it.load >= USABLE_PCT }
            // A cycle that ran short of clocks needed more work than it got to do.
            val demandScale = if (recordedSaturated && c.fps in 30.0..full) full / c.fps else 1.0
            for (d in domains) {
                val rec = c.domains.getValue(key(d))
                val capMhz = caps.getValue(d.path).toLong() / if (d.isGpu) 1_000_000 else 1_000
                // AyaSettings' mode or heat may hold a domain lower than our cap.
                val mhz = if (rec.effMhz in 1 until rec.ourMhz) minOf(capMhz.toInt(), rec.effMhz) else capMhz.toInt()
                val ran = if (rec.curMhz > 0) rec.curMhz else rec.effMhz
                val load = rec.load * ran * demandScale / mhz
                util[d.path] = load.toInt().coerceAtMost(100)
                saturation = maxOf(saturation, load / USABLE_PCT)
                capSum[d.path] = capSum.getValue(d.path) + capMhz.toDouble() / (d.steps.first().toLong() / if (d.isGpu) 1_000_000 else 1_000)
            }
            val sample = if (c.frames < AutoTdp.MIN_FRAMES) {
                FrameSample(c.fps, c.frames, c.late)
            } else {
                render++
                val fps = if (recordedSaturated) full / maxOf(1.0, saturation) else minOf(c.fps, full / maxOf(1.0, saturation))
                val frames = (fps * CYCLE_S).toInt()
                val lateNow = if (saturation <= 1.0) (if (recordedSaturated) 1 else c.late)
                else (frames * (1 - 1 / saturation) * 3).toInt().coerceAtMost(frames)
                if (fps < target * 0.96) missed++
                late += lateNow
                FrameSample(fps, frames, lateNow)
            }
            state = AutoTdp.next(state, domains, target, sample, util, c.temp >= AutoTdp.HOT_C)
            if (state.action == AutoAction.RAISED) raises++
        }
        return Result(render, missed, late, capSum.mapValues { it.value / cycles.size }, raises)
    }

    private fun key(d: Domain) = if (d.isGpu) "gpu" else "cpu" + d.path.substringAfter("/policy").substringBefore('/')

    @Test fun holdsTheTargetThroughARealSessionWhileCuttingDeep() {
        val r = replay(trace("ace_knight_witch.trace"), aceDomains)
        println("ACE Knight Witch replay: $r")
        // The session ran at 86–95 °C: recovery must not wait for the device to cool down. 36 of
        // its 578 rendering cycles miss the target even at full clocks.
        assertTrue("missed the target in too many cycles: $r", r.missed <= r.renderCycles * MAX_MISSED_SHARE)
        assertTrue("too many late frames: $r", r.late <= r.renderCycles * MAX_LATE_PER_CYCLE)
        // And it still saves where there is room: this game is held back by the prime core (2.2 GHz
        // needed at the median), while the GPU needs ~150 MHz and the mid cores have slack.
        // 0.5.0 here: 120 cycles missed, 5327 late frames, GPU at 0.62 and mid cores at 0.70 of top.
        assertTrue("GPU barely cut: $r", r.capShare.getValue(ClockPlan.GPU_MAX_FREQ) < 0.5)
        assertTrue("mid cores barely cut: $r", r.capShare.getValue(ClockPlan.cpuMaxPath(3)) < 0.8)
    }

    private companion object {
        /** Load at which a domain starts dropping frames. */
        const val USABLE_PCT = 95.0
        const val CYCLE_S = 2.2
        const val MAX_MISSED_SHARE = 0.13
        const val MAX_LATE_PER_CYCLE = 5.5
    }
}
