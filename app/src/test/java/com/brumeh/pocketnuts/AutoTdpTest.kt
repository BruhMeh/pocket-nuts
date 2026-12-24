package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.AutoState
import com.brumeh.pocketnuts.tdp.AutoStyle
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.Domain
import com.brumeh.pocketnuts.tdp.FrameSample
import com.brumeh.pocketnuts.tdp.KeyedWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTdpTest {
    private val mid = ClockPlan.cpuMaxPath(3)
    private val prime = ClockPlan.cpuMaxPath(7)
    private val gpu = ClockPlan.GPU_MAX_FREQ
    private val domains = listOf(
        Domain(mid, listOf("2707200", "2227200", "1708800")),
        Domain(prime, listOf("2956800", "2131200", "1593600")),
        Domain(gpu, listOf("1000000000", "860000000", "680000000"), isGpu = true),
    )
    private val smooth = FrameSample(fps = 60.0, frames = 120, late = 0)
    private val dropped = FrameSample(fps = 56.0, frames = 110, late = 12)
    private val quietLoad = mapOf(mid to 40, prime to 40, gpu to 60)

    private fun run(state: AutoState, sample: FrameSample?, util: Map<String, Int> = quietLoad, hot: Boolean = false) =
        AutoTdp.next(state, domains, 60, sample, util, hot)

    @Test fun cutsOnlyAfterTwoSmoothCyclesAndPrefersThePrime() {
        val one = run(AutoState(), smooth)
        assertEquals(AutoAction.HOLDING, one.action)
        val two = run(one, smooth)
        assertEquals(AutoAction.CUT, two.action)
        assertEquals(1, two.levels[prime]) // tie on load: the prime core goes first
        assertEquals(0, two.levels[gpu])
        // A cut that held: the next one comes after a single smooth cycle.
        assertEquals(AutoAction.CUT, run(two, smooth).action)
    }

    @Test fun cutsTheLeastLoadedDomain() {
        val s = run(run(AutoState(), smooth), smooth, util = mapOf(mid to 90, prime to 95, gpu to 30))
        assertEquals(1, s.levels[gpu])
    }

    @Test fun aDropRightAfterACutUndoesItAndSetsAFloor() {
        val cut = run(run(AutoState(), smooth), smooth)
        val reverted = run(cut, dropped)
        assertEquals(AutoAction.REVERTED, reverted.action)
        assertEquals(0, reverted.levels[prime])
        assertEquals(0, reverted.floors[prime])
        // From now on the prime is never cut again; the next cut goes elsewhere.
        val again = run(run(reverted, smooth), smooth)
        assertEquals(0, again.levels[prime])
        assertEquals(1, again.levels[mid])
    }

    @Test fun aHeavierSceneGivesTheBusiestDomainItsClocksBack() {
        val state = AutoState(levels = mapOf(mid to 2, prime to 2, gpu to 2))
        val s = run(state, dropped, util = mapOf(mid to 50, prime to 60, gpu to 99))
        assertEquals(AutoAction.RAISED, s.action)
        assertEquals(0, s.levels[gpu])
        assertEquals(2, s.levels[prime])
    }

    @Test fun neverRaisesWhenHotAndHoldsInMenus() {
        val state = AutoState(levels = mapOf(gpu to 2))
        assertEquals(AutoAction.HOLDING, run(state, dropped, hot = true).action)
        assertEquals(2, run(state, dropped, hot = true).levels[gpu])
        val menu = run(state, FrameSample(fps = 3.0, frames = 6, late = 0))
        assertEquals(AutoAction.WAITING, menu.action)
        assertEquals(2, menu.levels[gpu])
        assertEquals(AutoAction.WAITING, run(state, null).action)
    }

    @Test fun hitchesCountEvenWhenTheAverageFpsHolds() {
        // DMG, Crash Bandicoot at the bottom clocks: 61.3 FPS average but 7 late frames in ~6 s.
        val cut = run(run(AutoState(), smooth), smooth)
        assertEquals(AutoAction.REVERTED, run(cut, FrameSample(fps = 61.3, frames = 370, late = 7)).action)
        // 3 late frames: not smooth enough to cut further, not bad enough to undo.
        assertEquals(AutoAction.HOLDING, run(cut.copy(lastCut = null), FrameSample(fps = 62.0, frames = 370, late = 3)).action)
    }

    @Test fun aHitchOneCycleLaterIsStillBlamedOnTheCut() {
        // DMG log: CUT, then a borderline cycle (3 late), then 16 late frames.
        val cut = run(run(AutoState(), smooth), smooth)
        val borderline = run(cut, FrameSample(fps = 62.0, frames = 370, late = 3))
        assertEquals(AutoAction.HOLDING, borderline.action)
        val hitch = run(borderline, FrameSample(fps = 59.6, frames = 360, late = 16))
        assertEquals(AutoAction.REVERTED, hitch.action)
        assertEquals(0, hitch.levels[prime])
        // Two cycles on, it is no longer the cut's fault: the busiest domain gets its clocks back.
        val later = run(run(borderline, FrameSample(fps = 62.0, frames = 370, late = 3)), dropped, mapOf(mid to 40, prime to 70, gpu to 60))
        assertEquals(AutoAction.RAISED, later.action)
    }

    @Test fun aRaisedDomainIsNotCutBackRightAway() {
        val state = AutoState(levels = mapOf(mid to 1, prime to 2, gpu to 2))
        val raised = run(state, dropped, util = mapOf(mid to 50, prime to 60, gpu to 99))
        assertEquals(0, raised.floors[gpu])
        val again = run(run(raised, smooth), smooth, util = mapOf(mid to 50, prime to 60, gpu to 10))
        assertEquals(0, again.levels[gpu]) // least loaded, but floored: the cut goes to the middle cluster
        assertEquals(2, again.levels[mid])
    }

    @Test fun anEmulatorMenuAboveTheTargetIsNotCut() {
        // ARMSX2 pause menu at 62 FPS with a 30 FPS target (ACE, DQ8).
        val s = AutoTdp.next(AutoState(goodCycles = 5), domains, 30, FrameSample(62.5, 300, 0), quietLoad, hot = false)
        assertEquals(AutoAction.WAITING, s.action)
    }

    @Test fun aBigMissGivesHalfOfEveryWorkingCutBackAtOnce() {
        val state = AutoState(levels = mapOf(mid to 2, prime to 2, gpu to 1))
        val busy = mapOf(mid to 65, prime to 62, gpu to 70)
        val s = run(state, FrameSample(fps = 40.0, frames = 200, late = 40), busy)
        assertEquals(AutoAction.RAISED, s.action)
        assertEquals(mapOf(mid to 1, prime to 1, gpu to 0), s.levels)
        // And it does not go back below that: the next cuts stop at the new floors.
        val later = run(run(run(s, smooth, busy), smooth, busy), smooth, busy)
        assertEquals(mapOf(mid to 1, prime to 1, gpu to 0), later.levels)
    }

    @Test fun anIdleDomainIsCutTwoStepsAndABlamedCutIsUndoneWhole() {
        val idlePrime = mapOf(mid to 50, prime to 10, gpu to 60)
        val cut = run(AutoState(goodCycles = 1), smooth, idlePrime)
        assertEquals(AutoAction.CUT, cut.action)
        assertEquals(2, cut.levels[prime])
        val back = run(cut, dropped, idlePrime)
        assertEquals(AutoAction.REVERTED, back.action)
        assertEquals(0, back.levels[prime])
        assertEquals(0, back.floors[prime])
    }

    @Test fun aDoubleCutStopsAtTheFloorAndTheLastStep() {
        val idle = mapOf(mid to 50, prime to 10, gpu to 60)
        val floored = run(AutoState(levels = mapOf(prime to 0), floors = mapOf(prime to 1), goodCycles = 1), smooth, idle)
        assertEquals(1, floored.levels[prime])
        val bottom = run(AutoState(levels = mapOf(prime to 1), goodCycles = 1), smooth, idle)
        assertEquals(2, bottom.levels[prime]) // three steps: index 2 is the slowest
    }

    @Test fun reprobesAnIdleFloorTwoStepsAndABusyOneNot() {
        var s = AutoState(levels = mapOf(mid to 0, prime to 0, gpu to 2), floors = mapOf(mid to 0, prime to 0))
        val load = mapOf(mid to 70, prime to 10, gpu to 80)
        repeat(8) { s = run(s, smooth, load) }
        assertEquals(mapOf(mid to 0, prime to 2), s.floors)
    }

    @Test fun aBigMissLeavesAnIdleDomainCut() {
        // Measured on the ACE in GameNative: 51 FPS at a scene change, GPU at 78%, prime at 7%.
        val state = AutoState(levels = mapOf(mid to 0, prime to 2, gpu to 2))
        val s = run(state, FrameSample(fps = 51.0, frames = 100, late = 16), mapOf(mid to 40, prime to 7, gpu to 78))
        assertEquals(AutoAction.RAISED, s.action)
        assertEquals(mapOf(mid to 0, prime to 2, gpu to 1), s.levels)
        assertEquals(mapOf(gpu to 1), s.floors) // the prime can still go deeper later
    }

    @Test fun aCutsceneBelowTheTargetWithEverythingIdleKeepsTheCuts() {
        // A 24 FPS pre-rendered cutscene in a 30 FPS game: every domain has headroom, the clocks
        // are not what holds the frames back.
        val state = AutoState(levels = mapOf(mid to 2, prime to 2, gpu to 1), floors = mapOf(gpu to 2), calmCycles = 3)
        val idle = mapOf(mid to 30, prime to 20, gpu to 45)
        var s = state
        repeat(10) {
            s = AutoTdp.next(s, domains, 30, FrameSample(fps = 24.0, frames = 48, late = 48), idle, hot = false)
            assertEquals(AutoAction.HOLDING, s.action)
        }
        assertEquals(state.levels, s.levels)
        assertEquals(state.floors, s.floors)
        // No GPU load reading: it may be the limit, so this is not taken for idle.
        val unread = AutoTdp.next(s, domains, 30, FrameSample(fps = 24.0, frames = 48, late = 48), idle - gpu, hot = false)
        assertEquals(AutoAction.RAISED, unread.action)
        // Loaded: a real drop, clocks come back as before.
        val busy = AutoTdp.next(s, domains, 30, FrameSample(fps = 24.0, frames = 48, late = 48), idle + (gpu to 80), hot = false)
        assertEquals(AutoAction.RAISED, busy.action)
    }

    @Test fun nothingComesBackWhenTheLimitIsAnUncutDomain() {
        // The Knight Witch on the ACE: the prime core, uncut, at 97%; the GPU cut and at 74%.
        val state = AutoState(levels = mapOf(mid to 2, prime to 0, gpu to 2))
        val load = mapOf(mid to 40, prime to 97, gpu to 74)
        val drop = run(state, FrameSample(fps = 40.0, frames = 200, late = 40), load)
        assertEquals(AutoAction.HOLDING, drop.action)
        assertEquals(state.levels, drop.levels)
        val hitch = run(state, dropped, load)
        assertEquals(AutoAction.HOLDING, hitch.action)
        assertEquals(state.levels, hitch.levels)
    }

    @Test fun floorsAreReprobedOneStepAfterACalmStretch() {
        // A heavy scene left the GPU floored at level 0; the rest is already at the bottom.
        var s = AutoState(levels = mapOf(mid to 2, prime to 2, gpu to 0), floors = mapOf(gpu to 0))
        repeat(7) { s = run(s, smooth, util = mapOf(mid to 50, prime to 50, gpu to 40)) }
        assertEquals(0, s.levels[gpu]) // still floored
        s = run(s, smooth, util = mapOf(mid to 50, prime to 50, gpu to 40))
        assertEquals(1, s.floors[gpu]) // 8 calm cycles: one step deeper allowed
        assertEquals(1, s.levels[gpu])
        // A drop resets the count: no probe right after it.
        val dropped = run(s, dropped)
        assertEquals(0, dropped.calmCycles)
    }

    @Test fun neverCutsADomainWithoutHeadroom() {
        val s = run(run(AutoState(), smooth), smooth, util = mapOf(mid to 80, prime to 90, gpu to 76))
        assertEquals(AutoAction.HOLDING, s.action)
    }

    @Test fun stopsAtTheSlowestStep() {
        val state = AutoState(levels = mapOf(mid to 2, prime to 2, gpu to 2), goodCycles = 5)
        assertEquals(AutoAction.HOLDING, run(state, smooth).action)
    }

    @Test fun resumesOneStepAboveWhatItLearned() {
        val state = AutoState(levels = mapOf(mid to 2, prime to 1, gpu to 1), floors = mapOf(mid to 2, gpu to 1))
        val learned = AutoTdp.learn(domains, state, 60)
        assertEquals(mapOf(mid to 1708800L, prime to 2131200L, gpu to 860000000L), learned.levels)

        val resumed = AutoTdp.resume(learned, domains, 60)
        // One step of headroom on every cut domain; floors as they were.
        assertEquals(mapOf(mid to 1, prime to 0, gpu to 0), resumed.levels)
        assertEquals(mapOf(mid to 2, gpu to 1), resumed.floors)
    }

    @Test fun anotherTargetOrNothingSavedStartsFromTheCeiling() {
        val learned = AutoTdp.learn(domains, AutoState(levels = mapOf(mid to 2)), 60)
        assertEquals(AutoState(), AutoTdp.resume(learned, domains, 30))
        assertEquals(AutoState(), AutoTdp.resume(null, domains, 60))
    }

    @Test fun aLowerCeilingKeepsTheLearnedFrequencies() {
        // The profile now caps the mid cluster at 2227200: the learned 1708800 is index 1 there.
        val lower = listOf(Domain(mid, listOf("2227200", "1708800")))
        val learned = AutoTdp.learn(domains, AutoState(levels = mapOf(mid to 2), floors = mapOf(mid to 2)), 60)
        val resumed = AutoTdp.resume(learned, lower, 60)
        assertEquals(mapOf(mid to 0), resumed.levels)
        assertEquals(mapOf(mid to 1), resumed.floors)
    }

    @Test fun domainsStartAtTheCeiling() {
        val d = AutoTdp.domains(
            mapOf(prime to "1593600", gpu to "680000000"),
            mapOf(prime to listOf(595200, 1593600, 2131200, 2956800)),
            listOf(1_000_000_000L, 860_000_000L, 680_000_000L, 220_000_000L),
        )
        assertEquals(listOf("1593600", "595200"), d.single { it.path == prime }.steps)
        assertEquals(listOf("680000000", "220000000"), d.single { it.path == gpu }.steps)
    }

    @Test fun readsTheGamesLayerFromTimestats() {
        // Captured on the Pocket DMG with PPSSPP open, trimmed.
        val dump = """
            uid = 10159
            layerName = SurfaceView[org.ppsspp.ppsspp/org.ppsspp.ppsspp.PpssppActivity](BLAST)#636
            packageName =
            totalFrames = 120
            droppedFrames = 0
            averageFPS = 62.500
            present2present histogram is as below:
            0ms=0 15ms=0 16ms=110 17ms=0 33ms=6 50ms=4
            latch2present histogram is as below:
            0ms=0 15ms=120
            layerName = StatusBar#12
            totalFrames = 300
            averageFPS = 60.000
        """.trimIndent()
        val s = AutoTdp.parseTimestats(dump, "org.ppsspp.ppsspp", 60)!!
        assertEquals(120, s.frames)
        assertEquals(62.5, s.fps, 0.01)
        assertEquals(10, s.late) // 33 ms and 50 ms frames, over 1.5 × 16.7 ms
        assertEquals(20.0, s.low1!!, 0.01) // the slowest 1% of 120 frames sit in the 50 ms bucket
        // Overlay buckets ≤8 ≤17 ≤25 ≤34 ≤50 ≤67 >67 ms; from bucket 3 on, late at 60 FPS (> 25 ms).
        assertEquals(listOf(0, 110, 0, 6, 4, 0, 0), s.hist)
        assertEquals(3, AutoTdp.histSlowFrom(60))
        assertEquals(5, AutoTdp.histSlowFrom(30))
        assertNull(AutoTdp.parseTimestats(dump, "com.retroarch.aarch64", 60))
    }

    @Test fun readsALayerNamedWithoutThePackageByItsUid() {
        // Captured on the Pocket ACE with The Knight Witch in GameNative (uid 10175), trimmed.
        val dump = """
            uid = 10175
            layerName = gndrm-scanout#2174
            packageName =
            totalFrames = 120
            averageFPS = 62.500
            present2present histogram is as below:
            0ms=0 16ms=118 33ms=2
            uid = 1000
            layerName = app.gamenative/app.gamenative.MainActivity#2102
            totalFrames = 4
            averageFPS = 2.000
            present2present histogram is as below:
            0ms=0 500ms=4
        """.trimIndent()
        assertEquals(62.5, AutoTdp.parseTimestats(dump, "app.gamenative", 60, uid = 10175)!!.fps, 0.01)
        // Without the uid only the activity window matches: the 2 FPS users saw.
        assertEquals(2.0, AutoTdp.parseTimestats(dump, "app.gamenative", 60)!!.fps, 0.01)
        // A system uid owns layers of other apps too: never matched by uid.
        assertEquals(2.0, AutoTdp.parseTimestats(dump, "app.gamenative", 60, uid = 1000)!!.fps, 0.01)
    }

    /** A cumulative timestats block for one layer, as `--timestats -dump` (no -clear) prints it. */
    private fun cumulative(name: String, frames: Int, hist: String, avg: String = "62.500") = """
        uid = 10171
        layerName = $name
        packageName =
        totalFrames = $frames
        averageFPS = $avg
        present2present histogram is as below:
        $hist
    """.trimIndent()

    @Test fun framesAreCountedBetweenTwoCumulativeReads() {
        val pkg = "com.example.game"
        fun read(frames: Int, hist: String, at: Double, name: String = "$pkg/$pkg.Main#12") =
            AutoTdp.TimedCount(AutoTdp.timestatsCount(cumulative(name, frames, hist), pkg)!!, at)
        // 60 fps for 2.4 s between the reads: 144 frames, 140 of 16 ms and 4 of 33 ms.
        val a = read(1_000, "0ms=0 16ms=980 33ms=20", 100.0)
        val b = read(1_144, "0ms=0 16ms=1120 33ms=24", 102.4)
        val s = AutoTdp.windowSample(a, b, 60, 5.0)!!
        assertEquals(60.0, s.fps, 1e-9)
        assertEquals(144, s.frames)
        assertEquals(4, s.late)
        // SurfaceFlinger's own average still reads high; it is not what the window uses.
        assertEquals(62.5, b.count.avgFps, 0.0)
        // No earlier read, a reset (counts went down), another layer, a gap: a new baseline, never a negative FPS.
        assertNull(AutoTdp.windowSample(null, b, 60, 5.0))
        assertNull(AutoTdp.windowSample(b, read(30, "0ms=0 16ms=30", 104.8), 60, 5.0))
        assertNull(AutoTdp.windowSample(a, read(1_144, "0ms=0 16ms=1120 33ms=24", 102.4, "$pkg/$pkg.Main#13"), 60, 5.0))
        assertNull(AutoTdp.windowSample(a, read(1_400, "0ms=0 16ms=1376 33ms=24", 106.4), 60, 5.0))
        // A histogram bucket that went down is a reset too.
        assertNull(AutoTdp.windowSample(a, read(1_144, "0ms=0 16ms=1124 33ms=19", 102.4), 60, 5.0))
        // Thresholds: a true 58 fps at target 60 is still good for Balanced (0.97 x 0.96 x 60 = 55.9).
        assertEquals(55.872, 60 * AutoStyle.MODERATE.okFps * AutoTdp.FPS_SCALE, 1e-9)
    }

    @Test fun theLayerThatGrewMostIsTheGamesNotTheLargestTotal() {
        val pkg = "com.example.game"
        fun layer(id: Int, frames: Int, n16: Int) = AutoTdp.LayerCount("$pkg/$pkg.Main#$id", frames.toLong(), 62.5, mapOf(16 to n16))
        fun read(at: Double, vararg l: AutoTdp.LayerCount) = AutoTdp.LayersRead(l.toList(), at)
        // The game recreated its surface: the old layer stays in the dump with its total, the new one draws.
        val a = read(100.0, layer(1, 100_000, 100_000), layer(2, 0, 0))
        val b = read(102.4, layer(1, 100_000, 100_000), layer(2, 144, 144))
        val w = AutoTdp.window(a, b, 60, 5.0)!!
        assertEquals("$pkg/$pkg.Main#2", w.layer.name)
        assertEquals(60.0, w.sample.fps, 1e-9)
        // One cycle later still the new one.
        val c = read(104.8, layer(1, 100_000, 100_000), layer(2, 288, 288))
        assertEquals("$pkg/$pkg.Main#2", AutoTdp.window(b, c, 60, 5.0)!!.layer.name)
        // A layer first seen now, with the old one still: a new baseline, not a window of 0 FPS.
        assertNull(AutoTdp.window(read(100.0, layer(1, 100_000, 100_000)), read(102.4, layer(1, 100_000, 100_000), layer(3, 140, 140)), 60, 5.0))
        // A paused game (nothing grew, nothing new): a window with no frames, so AutoTDP holds.
        assertEquals(0, AutoTdp.window(c, read(107.2, layer(1, 100_000, 100_000), layer(2, 288, 288)), 60, 5.0)!!.sample.frames)
    }

    @Test fun aSwitchScreenOnOrNewSurfaceReadsRightWithinTwoCycles() {
        val b = "org.example.emu/org.example.emu.Main#5"
        fun layer(name: String, frames: Long) = AutoTdp.LayerCount(name, frames, 62.5, mapOf(16 to frames.toInt()))
        fun read(at: Double, complete: Boolean, vararg l: AutoTdp.LayerCount) = AutoTdp.LayersRead(l.toList(), at, complete)
        fun w(prev: AutoTdp.LayersRead?, now: AutoTdp.LayersRead) = AutoTdp.window(prev, now, 60, 5.0)
        // App switch, cycle by cycle (the app forgets the old app's reads at the switch):
        // 1, the switch: the new app's layer already has frames from before; nothing to compare: "—".
        val r1 = read(100.0, complete = true, layer(b, 5_000))
        assertNull(w(null, r1))
        // 2, the next read: a full window, 60.
        val r2 = read(102.4, complete = true, layer(b, 5_144))
        assertEquals(60.0, w(r1, r2)!!.sample.fps, 1e-9)
        // The clear runs after that dump, at 102.45: the next read counts from zero there. The clear drops
        // the ~4 frames still queued, a one-off 59.6.
        val cleared = AutoTdp.LayersRead(emptyList(), 102.45, complete = true)
        val r3 = read(104.8, complete = true, layer(b, 140))
        assertEquals(59.57, w(cleared, r3)!!.sample.fps, 0.01)
        // 4: back to 60.
        assertEquals(60.0, w(r3, read(107.2, complete = true, layer(b, 284)))!!.sample.fps, 1e-9)
        // Screen off for 30 s: the first read after it is a new baseline ("—"), the next one 60.
        val on = read(137.2, complete = true, layer(b, 300))
        assertNull(w(r3, on))
        assertEquals(60.0, w(on, read(139.6, complete = true, layer(b, 444)))!!.sample.fps, 1e-9)
        // A new surface while the earlier dump listed every layer: counted from zero at once.
        val c = "org.example.emu/org.example.emu.Main#6"
        val n = w(read(200.0, complete = true, layer(b, 9_000)), read(202.4, complete = true, layer(b, 9_000), layer(c, 144)))!!
        assertEquals(c, n.layer.name)
        assertEquals(60.0, n.sample.fps, 1e-9)
        // Only when the earlier dump could have left it out does it wait a read.
        assertNull(w(read(200.0, complete = false, layer(b, 9_000)), read(202.4, complete = false, layer(b, 9_000), layer(c, 144))))
        // Real layers only: "none" entries do not make a dump full.
        assertEquals(1, AutoTdp.layersListed("layerName = none\nlayerName = $b\nlayerName = none\n"))
    }

    @Test fun aRefreshRateChangeKeepsTheLayersCount() {
        // Pocket DS: SurfaceFlinger keeps one record of a layer per refresh rate, so a rate change lists the game's
        // layer twice; only the record of the rate in use grows.
        val pkg = "com.example.game"
        val raw = sf("two-records-after-refresh-change.txt")
        fun read(at: Double, first: Int, second: Int, complete: Boolean = true) = AutoTdp.LayersRead(
            AutoTdp.timestatsCounts(raw.replace("totalFrames = 3058", "totalFrames = $first").replace("totalFrames = 533", "totalFrames = $second"), pkg, uid = 10242),
            at, complete,
        )
        val a = read(100.0, 3_058, 533)
        assertEquals(listOf(3_591L), a.layers.map { it.frames })
        val b = read(102.4, 3_058, 641)
        assertEquals(45.0, AutoTdp.window(a, b, 60, 5.0)!!.sample.fps, 1e-9)
        // Back at the first rate.
        assertEquals(60.0, AutoTdp.window(b, read(104.8, 3_202, 641), 60, 5.0)!!.sample.fps, 1e-9)
        // Neither grows: a window without frames, which the repository counts to clear.
        assertEquals(0, AutoTdp.window(b, read(104.8, 3_058, 641), 60, 5.0)!!.sample.frames)
    }

    @Test fun aSecondRecordOfAKnownLayerCountsFromZero() {
        val pkg = "com.example.game"
        val name = "$pkg/$pkg.Main#7"
        fun read(at: Double, complete: Boolean, vararg records: String) = AutoTdp.LayersRead(AutoTdp.timestatsCounts(records.joinToString("\n"), pkg), at, complete)
        val first = cumulative(name, 10_000, "0ms=0 16ms=9990 33ms=10")
        for (complete in listOf(true, false)) {
            // The rate changed inside the window: 40 frames at the old one, 104 at the new one (11 and 22 ms at 90 Hz).
            val w = AutoTdp.window(
                read(100.0, complete, first),
                read(102.4, complete, cumulative(name, 10_040, "0ms=0 16ms=10030 33ms=10"), cumulative(name, 104, "0ms=0 11ms=34 16ms=1 22ms=69", avg = "45.974")),
                60, 5.0,
            )!!
            assertEquals(144, w.sample.frames)
            assertEquals(60.0, w.sample.fps, 1e-9)
            assertEquals(0, w.sample.late)
            assertEquals(144, w.sample.hist.sum())
        }
        // One record reads as before; of two, the average is the one's with the most frames.
        assertEquals(AutoTdp.LayerCount(name, 10_000, 62.5, mapOf(0 to 0, 16 to 9_990, 33 to 10)), AutoTdp.timestatsCount(first, pkg))
        assertEquals(62.5, AutoTdp.timestatsCount(cumulative(name, 104, "0ms=0 11ms=104", avg = "90.9") + "\n" + first, pkg)!!.avgFps, 0.0)
    }

    @Test fun framesTimestatsNeverCountedShowAgainstTheWindowsOwnIntervals() {
        val pkg = "com.example.game"
        fun layer(frames: Long, buckets: Map<Int, Int>) = AutoTdp.LayerCount("$pkg/$pkg.Main#7", frames, 60.0, buckets)
        // Ten minutes at 60, then a 30 FPS scene: the window's intervals say 30 and 30 are counted (no
        // --latency), although the average since the clear still says about 60.
        val before = layer(36_000, mapOf(16 to 36_000, 33 to 0))
        val after = layer(36_072, mapOf(16 to 36_000, 33 to 72))
        val slow = AutoTdp.window(AutoTdp.LayersRead(listOf(before), 0.0), AutoTdp.LayersRead(listOf(after), 2.4), 60, 5.0)!!
        assertEquals(30.0, slow.sample.fps, 1e-9)
        assertEquals(29.85, slow.intervalFps!!, 0.01)
        assertTrue(slow.sample.fps >= 0.75 * slow.intervalFps!!)
        // The DroidDeck Wayland layer: 14 % of the frames counted, their intervals still 16-17 ms.
        val counted = layer(36_020, mapOf(16 to 36_020, 33 to 0))
        val few = AutoTdp.window(AutoTdp.LayersRead(listOf(before), 0.0), AutoTdp.LayersRead(listOf(counted), 2.4), 60, 5.0)!!
        assertEquals(8.33, few.sample.fps, 0.01)
        assertTrue("goes to --latency", few.sample.fps < 0.75 * few.intervalFps!!)
    }

    private fun sf(name: String) = javaClass.getResourceAsStream("/surfaceflinger/$name")!!.bufferedReader().readText()

    @Test fun latencyCountsFramesTimestatsDropped() {
        // Pocket ACE, a DroidDeck game (uid 10171) at ~30 FPS: the timestats dump of the same moment
        // has no game layer, the layer's --latency lists its last 127 presents.
        assertNull(AutoTdp.parseTimestats(sf("pair1-timestats.txt"), "com.droiddeck.launcher", 60, uid = 10171))
        val s = AutoTdp.parseLatency(sf("pair1-latency.txt"), null, 60)!!
        assertEquals(127, s.frames)
        assertEquals(32.0, s.fps, 1.0)
        assertTrue(s.late > s.frames / 2) // mostly 33 ms apart: late at a 60 FPS target
        assertEquals(s.frames - 1, s.hist.sum())
    }

    @Test fun launcherLayersStillComeFromTimestats() {
        val (name, s) = AutoTdp.timestatsLayer(sf("full-dump-launcher-layers.txt"), "com.droiddeck.launcher", 60, uid = 10171)!!
        assertEquals("com.droiddeck.launcher/com.droiddeck.launcher.FrontEndActivity#2170", name)
        assertEquals(75, s.frames)
        assertEquals(62.5, s.fps, 0.01)
    }

    @Test fun latencyWindowAfterAWrappedBuffer() {
        // 127 presents 16.67 ms apart (2.1 s), then one still pending.
        val t0 = 42_000_000_000_000L
        val rows = (0 until 127).map { t0 + it * 16_666_667L }
        val dump = "16666666\n" + rows.joinToString("\n") { "$it\t$it\t$it" } + "\n${t0 + 3_000_000_000L}\t${Long.MAX_VALUE}\t0\n"
        // The previous read was 2.5 s ago, before the oldest kept row: fps from the rows' own span,
        // not 127 frames over 2.5 s (~51 FPS, a false drop).
        val wrapped = AutoTdp.parseLatency(dump, t0 - 400_000_000L, 60)!!
        assertEquals(60.0, wrapped.fps, 0.1)
        assertEquals(127, wrapped.frames)
        assertEquals(0, wrapped.late)
        // Not wrapped: only the presents after the previous newest one.
        val since = AutoTdp.parseLatency(dump, rows[50], 60)!!
        assertEquals(76, since.frames)
        assertEquals(60.0, since.fps, 0.1)
        // Nothing new, or nothing listed (the layer is gone): no sample.
        assertNull(AutoTdp.parseLatency(dump, rows.last(), 60))
        assertNull(AutoTdp.parseLatency("16666666\n", null, 60))
    }

    // The ACE after a reboot: AyaSettings' Gaming mode holds the prime core at 1593 of 2956 MHz.
    private val gamingMode = listOf(
        Domain(mid, listOf("2803200", "2707200")),
        Domain(prime, listOf("1593600", "1478400")),
        Domain(gpu, listOf("680000000", "615000000"), isGpu = true),
    )
    private val gamingSystem = mapOf(mid to 2803, prime to 1593, gpu to 680)
    private val tops = mapOf(mid to 2707, prime to 2956, gpu to 1000)
    private val missed = FrameSample(fps = 52.0, frames = 114, late = 20)

    @Test fun reportsTheModeHoldingAPrimeBoundGame() {
        val limit = AutoTdp.systemLimit(gamingMode, emptyMap(), mapOf(mid to 40, prime to 97, gpu to 50), missed, 60, gamingSystem, tops)
        assertEquals(AutoTdp.SystemLimit(prime, 1593, 2956), limit)
    }

    @Test fun noModeLimitWhenItIsNotTheCause() {
        val busy = mapOf(mid to 40, prime to 97, gpu to 50)
        // On target: nothing to explain.
        assertNull(AutoTdp.systemLimit(gamingMode, emptyMap(), busy, smooth, 60, gamingSystem, tops))
        // AutoTDP cut the prime core itself: it gives clocks back on its own.
        assertNull(AutoTdp.systemLimit(gamingMode, mapOf(prime to 1), busy, missed, 60, gamingSystem, tops))
        // The busiest domain is not near its limit.
        assertNull(AutoTdp.systemLimit(gamingMode, emptyMap(), mapOf(mid to 60, prime to 70, gpu to 50), missed, 60, gamingSystem, tops))
        // Max mode: 2956 is the top outside boost (3360), so nothing to report.
        val max = listOf(Domain(prime, listOf("2956800", "2841600")))
        assertNull(AutoTdp.systemLimit(max, emptyMap(), mapOf(prime to 97), missed, 60, mapOf(prime to 2956), tops))
        // The user's own profile caps the prime core lower than the mode: their choice.
        val profile = listOf(Domain(prime, listOf("1132800", "998400")))
        assertNull(AutoTdp.systemLimit(profile, emptyMap(), mapOf(prime to 97), missed, 60, mapOf(prime to 1593), tops))
    }

    @Test fun showsTheLimitWhenTheGameSwingsAroundItsTarget() {
        val l = AutoTdp.SystemLimit(prime, 1593, 2956)
        // Cycles 12-20 of a session on the ACE: limited, recovered, limited again.
        val seen = listOf(l, null, null, l, null, null, null, l, null)
        val shown = seen.indices.map { AutoTdp.shownLimit(seen.subList(0, it + 1)) }
        // Shown while 2 of the last 5 cycles had it.
        assertEquals(listOf(null, null, null, l, l, null, null, l, null), shown)
        assertNull(AutoTdp.shownLimit(listOf(l, null, null, null, null)))
    }

    @Test fun outOfReachOnlyWithEveryClockGivenBack() {
        val slow = FrameSample(fps = 41.0, frames = 82, late = 30)
        val busy = mapOf(mid to 40, prime to 97, gpu to 60)
        assertTrue(AutoTdp.outOfReach(domains, emptyMap(), slow, 60, busy))
        assertTrue(AutoTdp.outOfReach(domains, mapOf(prime to 0, gpu to 0), slow, 60, busy))
        // Something still cut: AutoTDP can give it back.
        assertFalse(AutoTdp.outOfReach(domains, mapOf(gpu to 1), slow, 60, busy))
        // On target, paused, or no frames read.
        assertFalse(AutoTdp.outOfReach(domains, emptyMap(), smooth, 60, busy))
        assertFalse(AutoTdp.outOfReach(domains, emptyMap(), FrameSample(fps = 5.0, frames = 10, late = 0), 60, busy))
        assertFalse(AutoTdp.outOfReach(domains, emptyMap(), null, 60, busy))
        // Every domain idle: a game capped under the target or a cutscene, more clocks would not help.
        assertFalse(AutoTdp.outOfReach(domains, emptyMap(), slow, 60, quietLoad))
        // An unread domain might be the busy one.
        assertTrue(AutoTdp.outOfReach(domains, emptyMap(), slow, 60, quietLoad - gpu))
    }

    @Test fun outOfReachShowsOnlyWhenItLasts() {
        // A heavy scene of a few cycles is not enough; most of the last ~30 s is.
        val scene = List(10) { false } + List(5) { true }
        assertFalse(AutoTdp.shownOutOfReach(scene))
        val lasting = List(15) { it % 4 != 0 } // swings around the target, mostly under it
        assertTrue(AutoTdp.shownOutOfReach(lasting))
        assertFalse(AutoTdp.shownOutOfReach(List(9) { true }))
    }

    @Test fun aNewGameStartsWithAnEmptyWindow() {
        val w = KeyedWindow<Boolean>(3)
        w.add("a", true)
        assertEquals(listOf(true, true, true), (1..3).map { w.add("a", true) }.last())
        assertEquals(listOf(false), w.add("b", false))
        assertEquals(listOf(false, true), w.add("b", true))
    }

    @Test fun theProfilesOwnCapIsNotASystemLimit() {
        // Pocket DMG, Economy preset: GPU capped at 550 of 1000 MHz by the profile; the effective limit
        // read back is our own write, so it looked like AyaSettings' mode.
        val economy = listOf(Domain(gpu, listOf("550000000", "475000000"), isGpu = true))
        val gpuBound = mapOf(gpu to 98)
        val held = mapOf(gpu to 550)
        val gpuTop = mapOf(gpu to 1000)
        assertNull(AutoTdp.systemLimit(economy, emptyMap(), gpuBound, missed, 60, held, gpuTop, profileMhz = mapOf(gpu to 550)))
        // A profile cap of 794 MHz with heat holding the GPU at 550: still the system's limit.
        val capped = listOf(Domain(gpu, listOf("794000000", "550000000"), isGpu = true))
        assertEquals(
            AutoTdp.SystemLimit(gpu, 550, 1000),
            AutoTdp.systemLimit(capped, emptyMap(), gpuBound, missed, 60, held, gpuTop, profileMhz = mapOf(gpu to 794)),
        )
    }

    @Test fun reportsTheGpuHeldByTheMode() {
        val limit = AutoTdp.systemLimit(gamingMode, emptyMap(), mapOf(mid to 30, prime to 40, gpu to 98), missed, 60, gamingSystem, tops)
        assertEquals(AutoTdp.SystemLimit(gpu, 680, 1000), limit)
    }

    @Test fun stylesDifferInWhatCountsAsSmoothAndWhatCanBeCut() {
        val atNinetySix = FrameSample(fps = 57.8, frames = 127, late = 3)
        val state = AutoState(goodCycles = 5)
        // 96% of 60 with 3 late frames: a hitch for Smooth, fine for Balanced, a cut for Aggressive.
        assertEquals(AutoAction.HOLDING, AutoTdp.next(state, domains, 60, atNinetySix, quietLoad, false, AutoStyle.CONSERVATIVE).action)
        assertEquals(AutoAction.HOLDING, AutoTdp.next(state, domains, 60, atNinetySix, quietLoad, false, AutoStyle.MODERATE).action)
        assertEquals(AutoAction.CUT, AutoTdp.next(state, domains, 60, atNinetySix, quietLoad, false, AutoStyle.AGGRESSIVE).action)
        // A domain at 80%: only Aggressive still cuts it.
        val busy = mapOf(mid to 80, prime to 80, gpu to 80)
        assertEquals(AutoAction.HOLDING, AutoTdp.next(state, domains, 60, smooth, busy, false, AutoStyle.MODERATE).action)
        assertEquals(AutoAction.CUT, AutoTdp.next(state, domains, 60, smooth, busy, false, AutoStyle.AGGRESSIVE).action)
    }

    @Test fun eachStyleLearnsUnderItsOwnKey() {
        assertEquals("app.gamenative/Hades.exe", AutoTdp.learnedKey("app.gamenative/Hades.exe", AutoStyle.MODERATE))
        assertEquals("app.gamenative/Hades.exe#AGGRESSIVE", AutoTdp.learnedKey("app.gamenative/Hades.exe", AutoStyle.AGGRESSIVE))
    }

    @Test fun coreLoadFromProcStat() {
        val a = AutoTdp.parseProcStat(sequenceOf("cpu0 100 0 100 800 0 0 0 0 0 0", "cpu 1 2 3 4 5"))
        val b = AutoTdp.parseProcStat(sequenceOf("cpu0 160 0 140 900 0 0 0 0 0 0"))
        assertEquals(mapOf(0 to 50), AutoTdp.coreLoad(a, b))
    }
}
