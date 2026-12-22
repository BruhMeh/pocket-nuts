package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.AutoState
import com.brumeh.pocketnuts.tdp.AutoStyle
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.Domain
import com.brumeh.pocketnuts.tdp.FrameSample
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Closed-loop replay of a real play session: The Knight Witch on the Pocket ACE (DroidDeck,
 * ~23 min, AutoTDP 60 FPS), in the format Performance › Session recording saves. A session shared
 * from another model or game becomes one more case here by dropping its file in `autotdp/`.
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

    private data class Cycle(val fps: Double, val frames: Int, val late: Int, val temp: Float, val domains: Map<String, Load>)

    /** A session as the app records it: its header gives the model's clock tables. */
    private class Session(val domains: List<Domain>, val cycles: List<Cycle>)

    private fun session(name: String): Session = sessionFrom(javaClass.getResourceAsStream("/autotdp/$name")!!.bufferedReader().readLines())

    private fun sessionFrom(lines: List<String>): Session {
        fun header(key: String) = lines.first { it.startsWith("# $key ") }.removePrefix("# $key ").split(' ')
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        val ceiling = header("ceiling")
        val steps = header("steps").mapValues { (_, v) -> v.split(',').map { it.toLong() } }
        fun path(key: String) = if (key == "gpu") ClockPlan.GPU_MAX_FREQ else ClockPlan.cpuMaxPath(key.removePrefix("cpu").toInt())
        val domains = AutoTdp.domains(
            ceiling.mapKeys { path(it.key) },
            steps.filterKeys { it != "gpu" }.map { (k, v) -> path(k) to v.map { it.toInt() } }.toMap(),
            steps["gpu"].orEmpty(),
        )
        val cycles = lines.filter { it.startsWith("trace ") }.map { line ->
            val kv = Regex("""(\w+)=(\S+)""").findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
            val loads = Regex("""(cpu\d+|gpu):(-?\d+):(-?\d+):(\d+):(\d+):(-?\d+):(-?\d+)""").findAll(line).associate { m ->
                val g = m.groupValues
                g[1] to Load(g[4].toInt(), g[5].toInt(), g[6].toInt(), g[7].toInt())
            }
            Cycle(kv.getValue("fps").toDouble(), kv.getValue("frames").toInt(), kv.getValue("late").toInt(), kv.getValue("t").toFloat(), loads)
        }
        return Session(domains, cycles)
    }

    private class Result(
        val renderCycles: Int,
        val missed: Int,
        val late: Int,
        val capShare: Map<String, Double>,
        val raises: Int,
        val avgFps: Double = 0.0,
    ) {
        override fun toString() =
            "missed=$missed/$renderCycles late=$late raises=$raises caps=" +
                capShare.entries.joinToString { (k, v) -> "${k.substringAfterLast("/policy").substringBefore('/').ifEmpty { "gpu" }}=${"%.2f".format(v)}" }
    }

    private fun replay(cycles: List<Cycle>, domains: List<Domain>, target: Int = 60, style: AutoStyle = AutoStyle.MODERATE): Result {
        // The sessions were recorded with averageFPS, ~4 % high (62.5 for a steady 60): back to true rates.
        val full = target.toDouble()
        var state = AutoState()
        var render = 0; var missed = 0; var late = 0; var raises = 0; var fpsSum = 0.0
        val capSum = domains.associate { it.path to 0.0 }.toMutableMap()
        for (recorded in cycles) {
            val c = recorded.copy(fps = recorded.fps * AutoTdp.FPS_SCALE)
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
                // The same ruler as before the change, on true rates.
                if (fps < target * 0.96 * AutoTdp.FPS_SCALE) missed++
                fpsSum += fps
                late += lateNow
                FrameSample(fps, frames, lateNow)
            }
            state = AutoTdp.next(state, domains, target, sample, util, c.temp >= AutoTdp.HOT_C, style)
            if (state.action == AutoAction.RAISED) raises++
        }
        return Result(render, missed, late, capSum.mapValues { it.value / cycles.size }, raises, fpsSum / maxOf(1, render))
    }

    private fun key(d: Domain) = if (d.isGpu) "gpu" else "cpu" + d.path.substringAfter("/policy").substringBefore('/')

    @Test fun holdsTheTargetThroughARealSessionWhileCuttingDeep() {
        val session = session("ace_knight_witch.trace")
        val r = replay(session.cycles, session.domains)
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

    @Test fun smoothMissesLessAndAggressiveCutsMore() {
        // The 23-minute session (prime core and GPU limited) and one held by the mid cores at their top.
        listOf("ace_knight_witch.trace", "ace_knight_witch_mid_cores.trace").forEach { name ->
            val s = session(name)
            val (smooth, balanced, aggressive) = AutoStyle.entries.map { replay(s.cycles, s.domains, style = it) }
            println("$name: smooth $smooth | balanced $balanced | aggressive $aggressive")
            assertTrue("$name misses: $smooth / $balanced", smooth.missed <= balanced.missed)
            assertTrue("$name misses: $balanced / $aggressive", balanced.missed <= aggressive.missed)
            assertTrue("$name late: $smooth / $aggressive", smooth.late <= aggressive.late)
            val gpu = listOf(smooth, balanced, aggressive).map { it.capShare.getValue(ClockPlan.GPU_MAX_FREQ) }
            assertTrue("$name GPU caps: $gpu", gpu[0] > gpu[1] && gpu[1] > gpu[2])
            val cpu = listOf(smooth, balanced, aggressive).map { r -> r.capShare.filterKeys { it != ClockPlan.GPU_MAX_FREQ }.values.sum() }
            assertTrue("$name CPU caps: $cpu", cpu[0] >= cpu[1] && cpu[1] >= cpu[2])
        }
    }

    /**
     * Every session in REPLAY_DIR (sessions shared or pulled from devices) under each AutoTDP
     * style; prints a table and checks nothing. Skipped without REPLAY_DIR.
     */
    @Test fun stylesReport() {
        val dir = System.getenv("REPLAY_DIR")?.let { java.io.File(it) } ?: return
        println("session|style|cycles|avgFps|missed%|late/cycle|raises|caps")
        dir.walk().filter { it.name.endsWith(".trace") }.sortedBy { it.name }.forEach { f ->
            val s = runCatching { sessionFrom(f.readLines()) }.getOrNull() ?: return@forEach
            if (s.cycles.count { it.frames >= AutoTdp.MIN_FRAMES } < 20) return@forEach
            AutoStyle.entries.forEach { style ->
                val r = replay(s.cycles, s.domains, style = style)
                println(
                    "${f.name.take(48)}|$style|${r.renderCycles}|${"%.1f".format(r.avgFps)}|" +
                        "${"%.1f".format(100.0 * r.missed / r.renderCycles)}|${"%.2f".format(r.late.toDouble() / r.renderCycles)}|" +
                        "${r.raises}|" + r.capShare.entries.joinToString(" ") { (k, v) -> "${keyOf(k)}=${"%.2f".format(v)}" },
                )
            }
        }
    }

    private fun keyOf(path: String) = if (path == ClockPlan.GPU_MAX_FREQ) "gpu" else "cpu" + path.substringAfter("/policy").substringBefore('/')

    private companion object {
        /** Load at which a domain starts dropping frames. */
        const val USABLE_PCT = 95.0
        const val CYCLE_S = 2.2
        const val MAX_MISSED_SHARE = 0.13
        const val MAX_LATE_PER_CYCLE = 5.5
    }
}
