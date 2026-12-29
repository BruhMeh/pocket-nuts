package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.DeviceCatalog
import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.device.PresetSpec
import com.brumeh.pocketnuts.tdp.AutoStyle
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.ControlState
import com.brumeh.pocketnuts.tdp.AyaMode
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.FrameSample
import com.brumeh.pocketnuts.tdp.FrontGrace
import com.brumeh.pocketnuts.tdp.OverlayMode
import com.brumeh.pocketnuts.tdp.PerfItem
import com.brumeh.pocketnuts.tdp.lastSeenBelongs
import com.brumeh.pocketnuts.tdp.code
import com.brumeh.pocketnuts.tdp.perfItem
import com.brumeh.pocketnuts.tdp.OverlayAnchor
import com.brumeh.pocketnuts.tdp.OverlayPlace
import com.brumeh.pocketnuts.tdp.OverlaySize
import com.brumeh.pocketnuts.tdp.OverlayPosition
import com.brumeh.pocketnuts.tdp.OverlayCorner
import com.brumeh.pocketnuts.tdp.overlaySpot
import com.brumeh.pocketnuts.tdp.Preset
import com.brumeh.pocketnuts.tdp.Telemetry
import com.brumeh.pocketnuts.tdp.TdpService
import com.brumeh.pocketnuts.tdp.TdpSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

class TdpTest {
    @Test fun readsTheThermalServiceWithoutZones() {
        // Pocket Air Mini as uid shell: no thermal zone readable, the thermal service answers.
        val out = """
            /sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq:2000000
            Current temperatures from HAL:
            	Temperature{mValue=65.861, mType=0, mName=CPU, mStatus=0}
            	Temperature{mValue=65.861, mType=1, mName=GPU, mStatus=0}
            	Temperature{mValue=25.0, mType=2, mName=BATTERY, mStatus=0}
            	Temperature{mValue=34.0, mType=3, mName=SKIN, mStatus=0}
            Current cooling devices from HAL:
        """.trimIndent()
        assertTrue(Telemetry.script(emptyList()).contains("dumpsys thermalservice"))
        val t = Telemetry.parse(out, emptyList())
        assertEquals(65.861f, t.cpuTemp!!, 0.01f)
        assertEquals(65.861f, t.gpuTemp!!, 0.01f)
        assertEquals(34f, t.skinTemp!!, 0.01f)
        assertFalse(t.hot)
        // With CPU zones the thermal service is not read.
        val zone = com.brumeh.pocketnuts.tdp.ThermalZone("cpu-0-0", "/sys/class/thermal/thermal_zone1/temp")
        assertFalse(Telemetry.script(listOf(zone)).contains("thermalservice"))
    }

    // Pocket ACE (SM8550 family): AyaSettings held the prime at 1593 MHz, GPU thermal level 6.
    private val hw = HardwareProbe.parse(
        """
        cpu|id=0|cpus=0 1 2|gov=performance|hwmin=307200|hwmax=2016000|curmin=307200|curmax=2016000|avail=307200 1209600 1612800 2016000
        cpu|id=3|cpus=3 4 5 6|gov=performance|hwmin=499200|hwmax=2803200|curmin=499200|curmax=2803200|avail=499200 1708800 2227200 2803200
        cpu|id=7|cpus=7|gov=performance|hwmin=595200|hwmax=3360000|curmin=595200|curmax=1593600|avail=595200 1593600 2131200 2707200 3360000
        gpu|model=Adreno740v2|freqs=1000000000 860000000 680000000 550000000 220000000|max=680000000|maxlvl=0|minlvl=4
        """.trimIndent(),
    )
    private val p7 = ClockPlan.cpuMaxPath(7)
    private val gpu = ClockPlan.GPU_MAX_FREQ
    private val freqs = hw.gpu!!.frequencies

    private val p3 = ClockPlan.cpuMaxPath(3)

    // AyaSettings in Gaming: devfreq/max_freq reads 680 MHz (its thermal level) but the GPU's
    // system value is the top step.
    private val balancedNow = mapOf(ClockPlan.cpuMaxPath(0) to "2016000", p3 to "2803200", p7 to "1593600", gpu to "680000000")
    private val start = ClockPlan.initialState(hw, balancedNow)

    @Test fun gpuSystemValueIsTheTopStep() {
        assertEquals("1000000000", start.system[gpu])
        assertEquals("1593600", start.system[p7])
    }

    @Test fun aReadingAtTheTopRegularStepIsTakenAtTheBoostTop() {
        // Pocket S2 Pro prime: regular steps end at 3052800, boost steps go up to 3302400.
        val s2 = HardwareProbe.parse(
            "cpu|id=7|cpus=7|gov=schedutil|hwmin=480000|hwmax=3302400|curmin=480000|curmax=3052800|avail=480000 2246400 3052800",
        )
        val low = mapOf(p7 to "3052800")
        assertEquals("3302400", ClockPlan.initialState(s2, low).system[p7])
        // A mode below the top regular step, and the Gaming mode at exactly that step, are kept.
        assertEquals("2246400", ClockPlan.initialState(s2, mapOf(p7 to "2246400")).system[p7])
        val gaming = com.brumeh.pocketnuts.device.PresetSpec(cpu = mapOf(7 to 3052800))
        assertEquals("3052800", ClockPlan.initialState(s2, low, gaming).system[p7])
        // The ACE's prime tops out at hwmax in its own list: nothing changes.
        assertEquals("3360000", ClockPlan.initialState(hw, mapOf(p7 to "3360000")).system[p7])
    }

    @Test fun capsNeverRaiseAboveTheSystem() {
        val t = ClockPlan.target(ClockCaps(cpu = mapOf(3 to 1708800, 7 to 2131200), gpuLevel = 3), start.system, freqs)
        assertEquals("1708800", t[p3])
        assertEquals("2016000", t[ClockPlan.cpuMaxPath(0)])
        // 2131 MHz is above AyaSettings' own 1593 MHz limit on the prime core: kept at 1593.
        assertEquals("1593600", t[p7])
        assertEquals("550000000", t[gpu])
    }

    @Test fun newCapIsWrittenThenHeldWithoutFightingHeat() {
        val caps = ClockCaps(cpu = mapOf(3 to 1708800), gpuLevel = 3)
        val s1 = ClockPlan.step(caps, start, balancedNow, freqs)
        assertEquals(mapOf(p3 to "1708800", gpu to "550000000"), s1.writes)
        // Heat lowered the GPU below our cap: nothing to do.
        val hot = balancedNow + (p3 to "1708800") + (gpu to "220000000")
        val s2 = ClockPlan.step(caps, s1.state, hot, freqs)
        assertEquals(emptyMap<String, String>(), s2.writes)
        assertEquals(emptySet<String>(), s2.overridden)
    }

    @Test fun aFasterAyaneoModeIsFollowedNotFought() {
        // Pocket Nuts caps only the middle cluster; AyaSettings goes Gaming → Max.
        val caps = ClockCaps(cpu = mapOf(3 to 1708800))
        val held = ClockPlan.step(caps, start, balancedNow, freqs).state
        val max = balancedNow + (p3 to "2803200") + (p7 to "3360000") + (gpu to "1000000000")
        val s = ClockPlan.step(caps, held, max, freqs)
        // The prime (not ours) is simply left at Max; our middle-cluster cap is put back.
        assertEquals(mapOf(p3 to "1708800"), s.writes)
        assertEquals(setOf(p3), s.overridden)
        assertEquals("3360000", s.state.system[p7])
        assertEquals("2803200", s.state.system[p3])
        // Dropping the cap now hands the cluster back at the new Max value, not the old Gaming one.
        val released = ClockPlan.step(ClockCaps(), s.state, max + (p3 to "1708800"), freqs)
        assertEquals(mapOf(p3 to "2803200"), released.writes)
        assertEquals(emptyMap<String, String>(), released.state.ours)
    }

    @Test fun aSlowerAyaneoModeIsSeenThroughTheGovernor() {
        // AyaSettings in Max (performance); PPSSPP in front with a Gaming-like cap on the prime.
        val max = balancedNow + (p3 to "2803200") + (p7 to "3360000")
        val gaming = ClockCaps(cpu = mapOf(3 to 2803200, 7 to 1593600))
        val held = ClockPlan.step(gaming, ClockPlan.initialState(hw, max), max, freqs, "performance").state
        // The user picks Balanced (walt): AyaSettings rewrites every cluster, over our cap too.
        val balanced = max + (p3 to "1785600") + (p7 to "1593600")
        val s = ClockPlan.step(gaming, held, balanced, freqs, "walt")
        assertEquals(emptyMap<String, String>(), s.writes) // the 2803 cap is clamped to 1785: nothing raised
        assertEquals("1785600", s.state.system[p3])
        assertEquals("1593600", s.state.system[p7])
        // Back to Home (no cap): nothing is raised above Balanced.
        val home = ClockPlan.step(ClockCaps(), s.state, balanced, freqs, "walt")
        assertEquals(emptyMap<String, String>(), home.writes)
        assertEquals(emptyMap<String, String>(), home.state.ours)
    }

    @Test fun heatNeverLowersTheCeiling() {
        // ACE, AutoTDP holding the prime at 1132 MHz under AyaSettings Max (3360).
        val max = balancedNow + (p3 to "2803200") + (p7 to "3360000")
        val held = ClockPlan.step(ClockCaps(cpu = mapOf(7 to 1132800)), ClockPlan.initialState(hw, max), max, freqs, "performance").state
        // Heat pulls both the held prime and the free middle cluster below what was set.
        val hot = max + (p3 to "2227200") + (p7 to "864000")
        val s = ClockPlan.step(ClockCaps(), held, hot, freqs, "performance")
        // Releasing the prime gives back Max, and the middle cluster's ceiling stays at Max.
        assertEquals(mapOf(p7 to "3360000"), s.writes)
        assertEquals("2803200", s.state.system[p3])
        assertEquals("3360000", s.state.system[p7])
    }

    @Test fun aNodeHeldAboveOurCapIsNotTheSystemsValue() {
        // Pocket MICRO 2 under AyaSettings Max: AutoTDP cuts the prime to 844.8 MHz, something holds
        // it at 1075.2 MHz. Clock control off must give back Max, not 1075.2.
        val max = balancedNow + (p3 to "2803200") + (p7 to "3360000")
        val cut = ClockCaps(cpu = mapOf(7 to 844800))
        val held = ClockPlan.step(cut, ClockPlan.initialState(hw, max), max, freqs, "performance").state
        val s = ClockPlan.step(cut, held, max + (p7 to "1075200"), freqs, "performance")
        assertEquals(mapOf(p7 to "844800"), s.writes)
        assertEquals(setOf(p7), s.overridden)
        assertEquals("3360000", s.state.system[p7])
        assertEquals(mapOf(p7 to "3360000"), ClockPlan.release(s.state))
    }

    @Test fun maxAfterBalancedWritesTheSystemsValues() {
        val max = balancedNow + (p3 to "2803200") + (p7 to "3360000")
        val balanced = ClockCaps(cpu = mapOf(3 to 1785600, 7 to 2131200))
        var st = ClockPlan.step(balanced, ClockPlan.initialState(hw, max), max, freqs, "performance").state
        // A boost holds the prime above Balanced for a while.
        st = ClockPlan.step(balanced, st, max + (p3 to "1785600") + (p7 to "2400000"), freqs, "performance").state
        val m = ClockPlan.step(ClockCaps(), st, max + (p3 to "1785600") + (p7 to "2131200"), freqs, "performance")
        assertEquals(mapOf(p3 to "2803200", p7 to "3360000"), m.writes)
    }

    @Test fun aSlowerModeWithTheSameGovernorIsNotLearnedUnderOurCap() {
        // Known limit: AyaSettings Max → a slower mode that keeps the governor writes 2131.2 MHz over our
        // 1132.8 MHz cap on the prime. That is only re-asserted, so release gives back Max's 3360 MHz.
        val max = balancedNow + (p3 to "2803200") + (p7 to "3360000")
        val caps = ClockCaps(cpu = mapOf(7 to 1132800))
        val held = ClockPlan.step(caps, ClockPlan.initialState(hw, max), max, freqs, "performance").state
        val s = ClockPlan.step(caps, held, max + (p7 to "2131200"), freqs, "performance")
        assertEquals(mapOf(p7 to "1132800"), s.writes)
        assertEquals("3360000", s.state.system[p7])
        assertEquals(mapOf(p7 to "3360000"), ClockPlan.release(s.state))
    }

    // AYANEO's mode file for this test hardware, current mode Max: cpu0-2 2016 MHz, 3-6 2803 MHz, 7 3360 MHz.
    private val modeMax = (0..2).associateWith { 2016000 } + (3..6).associateWith { 2803200 } + mapOf(7 to 3360000)

    @Test fun aPollutedSavedStateIsRaisedToTheModesValues() {
        // Saved by a build that followed a node held above our cap: the prime's "system" is 1075 MHz
        // and the node still reads it, so no reading would ever heal it.
        val polluted = ControlState(system = start.system + (p7 to "1075200") + (p3 to "1056000"), governor = "performance")
        val floor = ClockPlan.floor(hw, modeMax, "performance", hasModeFile = true)
        val fixed = ClockPlan.sanitized(polluted, floor)
        assertEquals("3360000", fixed.system[p7])
        assertEquals("2803200", fixed.system[p3])
        // Balanced is now a real cap again, and Max then writes the mode's values.
        val bal = ClockCaps(cpu = mapOf(3 to 1785600, 7 to 2131200))
        val now = balancedNow + (p3 to "1056000") + (p7 to "1075200")
        val b = ClockPlan.step(bal, fixed, now, freqs, "performance")
        assertEquals("1785600", b.writes[p3])
        assertEquals("2131200", b.writes[p7])
        val m = ClockPlan.step(ClockCaps(), b.state, now + (p3 to "1785600") + (p7 to "2131200"), freqs, "performance")
        assertEquals("2803200", m.writes[p3])
        assertEquals("3360000", m.writes[p7])
        // Straight to Max with the nodes still stuck: they are written up once, then left alone.
        val max1 = ClockPlan.step(ClockCaps(), fixed, now, freqs, "performance")
        assertEquals(mapOf(p3 to "2803200", p7 to "3360000"), max1.writes)
        val max2 = ClockPlan.step(ClockCaps(), ClockPlan.sanitized(max1.state, floor), now + (p3 to "2803200") + (p7 to "3360000"), freqs, "performance")
        assertEquals(emptyMap<String, String>(), max2.writes)
    }

    @Test fun clockControlOffWritesTheModesValuesEvenWithNothingRecordedAsHeld() {
        // The caps were applied but their write reported a failure, so nothing was recorded as ours.
        val saved = ControlState(system = start.system + (p7 to "1075200"), governor = "performance")
        val off = ClockPlan.release(saved, ClockPlan.floor(hw, modeMax, "performance", hasModeFile = true))
        assertEquals("3360000", off[p7])
        assertEquals("2803200", off[p3])
        assertEquals("2016000", off[ClockPlan.cpuMaxPath(0)])
        // Without a floor (slower mode, no mode file) only held nodes are written, as before.
        assertEquals(emptyMap<String, String>(), ClockPlan.release(saved))
    }

    @Test fun aWriteThatReportedAFailureStaysHeld() {
        val before = ControlState(system = start.system, ours = mapOf(p3 to "1708800"))
        val next = ControlState(system = start.system, ours = mapOf(p7 to "1132800"))
        assertEquals(mapOf(p3 to "1708800", p7 to "1132800"), ClockPlan.afterFailedWrite(before, next).ours)
    }

    @Test fun theFloorComesFromTheModeFileElseTheHardwareTopOnlyWithoutOne() {
        assertEquals("2803200", ClockPlan.floor(hw, modeMax, "walt", hasModeFile = true)[p3])
        // No mode file on the model: the hardware top under performance, nothing under a slower governor.
        assertEquals("3360000", ClockPlan.floor(hw, null, "performance\n", hasModeFile = false)[p7])
        assertEquals(emptyMap<String, String>(), ClockPlan.floor(hw, null, "walt", hasModeFile = false))
        // The model has a file that could not be read: no floor, never the top (its Gaming can sit under it).
        assertEquals(emptyMap<String, String>(), ClockPlan.floor(hw, null, "performance", hasModeFile = true))
    }

    @Test fun aSlowerModesFloorIsItsOwnValues() {
        // AyaSettings Balanced in the file, below the hardware top: its values are the system's, not the top.
        val balanced = (0..2).associateWith { 1612800 } + (3..6).associateWith { 2227200 } + mapOf(7 to 2131200)
        val floor = ClockPlan.floor(hw, balanced, "walt", hasModeFile = true)
        assertEquals("2131200", floor[p7])
        val st = ControlState(system = start.system + (ClockPlan.cpuMaxPath(0) to "1612800") + (p3 to "2227200") + (p7 to "2131200"))
        assertEquals(st, ClockPlan.sanitized(st, floor))
        assertEquals("2131200", ClockPlan.release(st, floor)[p7])
    }

    @Test fun gamingUnderTheHardwareTopIsKept() {
        // Pocket DMG Gaming: policy3 at 2707200, under its 2803200 top (here the middle cluster).
        val gaming = modeMax + (3..6).associateWith { 2707200 }
        assertEquals("2707200", ClockPlan.floor(hw, gaming, "performance", hasModeFile = true)[p3])
    }

    @Test fun theModeIsReadAgainOnAnyChangeAndAFailedReadLeavesNoFloor() {
        val t = com.brumeh.pocketnuts.tdp.ModeTracker()
        assertTrue(t.stale("4", "performance"))
        t.read("4", "performance", modeMax)
        assertFalse(t.stale("4", "performance"))
        assertEquals("3360000", t.floor(hw, "4", "performance")[p7])
        // Max → Eco: governor and index change, and the read fails: no Max values left behind.
        assertTrue(t.stale("0", "powersave"))
        t.read("0", "powersave", null)
        assertEquals(emptyMap<String, String>(), t.floor(hw, "0", "powersave"))
        // Max → Gaming keeps the governor: the index alone triggers a read.
        t.read("4", "performance", modeMax)
        assertFalse(t.stale("4", "performance"))
        assertTrue(t.stale("3", "performance"))
        // No AYANEO folder: no read, the hardware top under performance.
        assertFalse(t.stale(AyaMode.NO_MODE_FILE, "performance"))
        assertEquals("3360000", t.floor(hw, AyaMode.NO_MODE_FILE, "performance")[p7])
        // Folder there but nothing readable: no floor.
        assertFalse(t.stale("unknown", "performance"))
        assertEquals(emptyMap<String, String>(), t.floor(hw, "unknown", "performance"))
    }

    @Test fun readsTheModeIndexLine() {
        assertEquals("4", AyaMode.index("fg|x\nayamode|4\n"))
        assertEquals("none", AyaMode.index("ayamode|none"))
        assertEquals(null, AyaMode.index("fg|x"))
    }

    @Test fun releaseLiftsTheMediatekLimitOnlyAtTheSystemsOwnValue() {
        val p6 = ClockPlan.cpuMaxPath(6)
        val system = mapOf(p6 to "1800000")
        // Back to the system's own value: the hard limit is lifted.
        assertEquals("echo 1800000 > $p6 || echo 0 -1 > ${ClockPlan.PPM_MAX}", ClockPlan.writeScript(mapOf(p6 to "1800000"), system, listOf(6)))
        // A floor above the saved value is written as is, so a mode that limits through PPM keeps its limit.
        assertEquals("echo 2000000 > $p6 || echo 0 2000000 > ${ClockPlan.PPM_MAX}", ClockPlan.writeScript(mapOf(p6 to "2000000"), system, listOf(6)))
    }

    @Test fun aCycleThatBeganBeforeAStopDoesNotRearmTheWatchdog() = kotlinx.coroutines.runBlocking {
        val gate = com.brumeh.pocketnuts.tdp.ControlGate()
        var armed = 0
        val epoch = gate.epoch // the cycle starts
        gate.stop { armed = 0 } // clock control off: restore sets the watchdog for nothing held
        gate.write(epoch) { armed++ } // the cycle's closing guard()
        assertEquals(0, armed)
    }

    @Test fun theModeIndexScriptTellsNoFileFromUnreadableStorage() {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        // From a file: on Windows the JVM breaks the quotes of a `sh -c` argument.
        fun run(root: String): String? {
            val f = java.io.File.createTempFile("idx", ".sh").apply { writeText(AyaMode.indexScript(root) + "\n") }
            val out = ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
            f.delete()
            return AyaMode.index(out) ?: "raw: $out"
        }
        val dir = java.nio.file.Files.createTempDirectory("aya").toFile()
        try {
            // Storage not there yet (before it is mounted at boot): unknown, so no hardware-top floor.
            assertEquals("unknown", run(java.io.File(dir, "missing").path.replace('\\', '/')))
            // Storage readable, no AYANEO folder: no mode file on this model.
            assertEquals("none", run(dir.path.replace('\\', '/')))
            // A mode file, with spaces around the colon.
            java.io.File(dir, ".aya").mkdir()
            java.io.File(dir, ".aya/aya_performance_mode_v1.config").writeText("""{"currentMode" : 3, "modeConfigurations":{}}""")
            assertEquals("3", run(dir.path.replace('\\', '/')))
            // When it was saved, finer than a second; a stat that fails takes nothing else with it.
            val script = AyaMode.indexScript(dir.path.replace('\\', '/'))
            fun output(before: String = ""): Pair<Int, String> {
                val f = java.io.File.createTempFile("idx", ".sh").apply { writeText("$before\n$script\n") }
                val p = ProcessBuilder("sh", f.path).start()
                return (p.inputStream.bufferedReader().readText() to p.waitFor()).let { (o, rc) -> rc to o }.also { f.delete() }
            }
            assertTrue(output().second, Regex("""\d\d:\d\d:\d\d\.\d+""").containsMatchIn(AyaMode.time(output().second).orEmpty()))
            val (rc, out) = output("stat() { return 1; }")
            assertEquals(listOf(0, "3", null), listOf(rc, AyaMode.index(out), AyaMode.time(out)))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun aStopWaitsForTheWriteInProgressAndLaterWritesAreSkipped() = kotlinx.coroutines.runBlocking {
        val gate = com.brumeh.pocketnuts.tdp.ControlGate()
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        val epoch = gate.epoch
        val writing = kotlinx.coroutines.CompletableDeferred<Unit>()
        val w = launch(kotlinx.coroutines.Dispatchers.Default) {
            gate.write(epoch) {
                writing.complete(Unit)
                kotlinx.coroutines.delay(100)
                order += "cap"
            }
        }
        writing.await()
        gate.stop { order += "restore" }
        w.join()
        // The same cycle's next write, after the stop, does not happen.
        assertEquals(null, gate.write(epoch) { order += "late cap" })
        assertEquals(listOf("cap", "restore"), order)
        // A cycle that starts after the stop writes again.
        assertEquals(Unit, gate.write(gate.epoch) { })
    }

    @Test fun readsTheCurrentModesCpuLimits() {
        val text = """{"currentMode":1,"modeConfigurations":{"1":{"cpuFrequencies":[{"cpuId":0,"selectedFrequency":1420800},{"cpuId":7,"selectedFrequency":2265600}]},"4":{"cpuFrequencies":[{"cpuId":0,"selectedFrequency":1804800}]}}}"""
        assertEquals(mapOf(0 to 1420800, 7 to 2265600), AyaMode.currentCpus(text))
        assertEquals(null, AyaMode.currentCpus("not json"))
    }

    @Test fun stopReleasesOnlyOurNodes() {
        val held = ClockPlan.step(ClockCaps(gpuLevel = 3), start, balancedNow, freqs).state
        assertEquals(mapOf(gpu to "1000000000"), ClockPlan.release(held))
    }

    @Test fun cpuWritesFallBackToTheMediatekHardLimit() {
        // Konkr Pocket Block: policy0 and policy6 are PPM clusters 0 and 1.
        val p6 = ClockPlan.cpuMaxPath(6)
        val system = mapOf(ClockPlan.cpuMaxPath(0) to "1800000", p6 to "2000000", gpu to "1000000000")
        val script = ClockPlan.writeScript(mapOf(p6 to "1295000", gpu to "800000000"), system, listOf(6, 0))
        assertEquals(
            "echo 1295000 > $p6 || echo 1 1295000 > ${ClockPlan.PPM_MAX}\necho 800000000 > $gpu",
            script,
        )
        // Giving the system's value back lifts the PPM limit.
        assertEquals(
            "echo 2000000 > $p6 || echo 1 -1 > ${ClockPlan.PPM_MAX}",
            ClockPlan.writeScript(mapOf(p6 to "2000000"), system, listOf(0, 6)),
        )
    }

    @Test fun gamingPresetMatchesTheMeasuredAyaneoMode() {
        val catalog = DeviceCatalog.parse(java.io.File("src/main/assets/devices/devices.json").readText())
        val spec = catalog.profiles.single { it.id == "pocket_ace" }.presets.getValue("gaming")
        val caps = ClockPlan.preset(hw, Preset.GAMING, spec)
        assertEquals(mapOf(0 to 2016000, 3 to 2803200, 7 to 1593600), caps.cpu)
        assertEquals(680_000_000L, freqs[caps.gpuLevel!!])
    }

    @Test fun theBoostCheckFollowsTheSameGamingSpec() {
        // DMG and DS: mid cluster table top 2707200, boost 2803200 (cpuinfo_max), held at the table top now.
        val mid = HardwareProbe.parse(
            "cpu|id=3|cpus=3 4 5 6|gov=walt|hwmin=499200|hwmax=2803200|curmin=499200|curmax=2707200|avail=499200 1708800 2707200",
        )
        val p3 = ClockPlan.cpuMaxPath(3)
        val now = mapOf(p3 to "2707200")
        val catalog = DeviceCatalog.parse(java.io.File("src/main/assets/devices/devices.json").readText())
        fun kept(id: String) = ClockPlan.initialState(mid, now, catalog.profiles.single { it.id == id }.presets.getValue("gaming")).system[p3]
        // The DMG's Gaming sets the table top itself: the system keeps it.
        assertEquals("2707200", kept("pocket_dmg"))
        // The DS's sets the boost top: the table top is a momentary limit there.
        assertEquals("2803200", kept("pocket_ds"))
    }

    @Test fun everyModelHasAGamingPreset() {
        // No AYANEO mode read and none measured: between Balanced (0.8) and Max, on real steps.
        val g = ClockPlan.preset(hw, Preset.GAMING, null)
        assertEquals(mapOf(0 to 1612800, 3 to 2227200, 7 to 2707200), g.cpu)
        assertEquals(1, g.gpuLevel) // 900 MHz → 860
    }

    @Test fun presetsSnapToRealSteps() {
        val eco = ClockPlan.preset(hw, Preset.ECONOMY)
        assertEquals(1209600, eco.cpu[0]) // 60% of 2016 MHz = 1209.6
        assertEquals(1593600, eco.cpu[7]) // 60% of 3360 = 2016 → 1593.6 is the step below
        assertEquals(3, eco.gpuLevel) // 600 MHz → 550
        assertEquals(ClockCaps(), ClockPlan.preset(hw, Preset.MAX))
    }

    @Test fun gamesOverrideTheDefault() {
        val s = TdpSettings(default = ClockCaps(gpuLevel = 2), games = mapOf("org.ppsspp.ppsspp" to ClockCaps(gpuLevel = 4)))
        assertEquals(4, s.capsFor("org.ppsspp.ppsspp").gpuLevel)
        assertEquals(2, s.capsFor("com.ayaneo.home").gpuLevel)
        assertEquals(2, s.capsFor(null).gpuLevel)
    }

    @Test fun briefAppsOverAGameKeepItsProfile() {
        val game = listOf("org.dolphinemu.dolphinemu")
        val home = "com.ayaneo.home"
        val g = FrontGrace()
        fun at(sec: Int, vararg front: String) = g.apply(front.toList(), sec * 1000L) { it == home }
        assertEquals(listOf(home), at(0, home))
        // From the launcher, a game takes over right away.
        assertEquals(game, at(2, game[0]))
        // Share sheet then permission dialog over the game, 4 s in all: the game stays in front.
        assertEquals(game, at(4, "com.android.intentresolver"))
        assertEquals(game, at(6, "com.google.android.permissioncontroller"))
        assertEquals(game, at(8, game[0]))
        // A real switch: held under 5 s, then it goes through.
        assertEquals(game, at(10, "com.android.chrome"))
        assertEquals(game, at(14, "com.android.chrome"))
        assertEquals(listOf("com.android.chrome"), at(16, "com.android.chrome"))
        // Going home is never held: clocks and profile are released at once.
        assertEquals(listOf(home), at(18, home))
        assertEquals(game, at(20, game[0]))
        assertEquals(listOf(home), at(22, home))
        // No reading of the front at all is not going home: held like any other change.
        assertEquals(game, at(24, game[0]))
        assertEquals(game, at(26))
    }

    @Test fun aLaunchableAppTakesOverAtOnceADialogWaits() {
        val dolphin = "org.dolphinemu.dolphinemu"
        val retroarch = "com.retroarch.aarch64"
        val launchable = setOf(dolphin, retroarch)
        val g = FrontGrace()
        fun at(sec: Int, vararg front: String) = g.apply(front.toList(), sec * 1000L, { it in launchable }) { it == "com.ayaneo.home" }
        assertEquals(listOf(dolphin), at(0, dolphin))
        // A switch from recents to another app with a launcher activity: no hold.
        assertEquals(listOf(retroarch), at(2, retroarch))
        // A dialog or AYANEO's side panel over it (no launcher activity): held for 5 s as before.
        assertEquals(listOf(retroarch), at(4, "com.android.intentresolver"))
        assertEquals(listOf(retroarch), at(8, "com.ayaneo.gamewindow"))
        assertEquals(listOf("com.ayaneo.gamewindow"), at(10, "com.ayaneo.gamewindow"))
    }

    @Test fun backToTheGameFromSettingsTakesOverAtOnce() {
        val game = "org.dolphinemu.dolphinemu"
        val settings = "com.android.settings"
        val home = "com.ayaneo.home"
        // Both have a launcher activity; Settings also counts as a launcher (FallbackHome) on some models.
        for (settled in listOf(setOf(home), setOf(home, settings))) {
            val g = FrontGrace()
            fun at(ms: Long, vararg front: String) = g.apply(front.toList(), ms, { it == game || it == settings }) { it in settled }
            assertEquals(listOf(game), at(0, game))
            assertEquals(listOf(settings), at(2_000, settings))
            assertEquals(listOf(settings), at(10_000, settings))
            // The cycle that first sees the game again follows it: the profile applies on that cycle.
            assertEquals(listOf(game), at(12_000, game))
        }
        // Before the launchable rule the return was held for the grace (5 s), plus up to a cycle: about 8 s.
        val old = FrontGrace()
        fun before(ms: Long, vararg front: String) = old.apply(front.toList(), ms) { it == home }
        before(0, game)
        before(2_000, settings)
        before(8_000, settings)
        assertEquals(listOf(settings), before(10_000, game))
        assertEquals(listOf(game), before(16_000, game))
    }

    @Test fun anAppSwitchReadsNoZeroAndTheRateAtTheSecondCycle() {
        // The research's sequence: Dolphin at 60, a switch to RetroArch from recents, RetroArch at 60.
        val dolphin = "org.dolphinemu.dolphinemu"
        val retroarch = "com.retroarch.aarch64"
        val g = FrontGrace()
        var pkg: String? = null
        var last: AutoTdp.LayersRead? = null
        val shown = mutableListOf<String>()
        fun layer(p: String, frames: Long) = AutoTdp.LayerCount("$p/$p.Main#1", frames, 62.5, mapOf(16 to frames.toInt()))
        // Each cycle: what is in front, and the cumulative counts of both apps' layers (Dolphin's frozen after the switch).
        val cycles = listOf(
            Triple(listOf(dolphin), 1_000L, 0L), Triple(listOf(dolphin), 1_144L, 0L),
            Triple(listOf(retroarch), 1_150L, 100L), Triple(listOf(retroarch), 1_150L, 244L), Triple(listOf(retroarch), 1_150L, 388L),
        )
        cycles.forEachIndexed { i, (front, d, r) ->
            val now = i * 2.4
            val fg = g.apply(front, (now * 1000).toLong(), { true }) { false }.first()
            if (fg != pkg) { pkg = fg; last = null }
            val read = AutoTdp.LayersRead(listOf(if (fg == dolphin) layer(dolphin, d) else layer(retroarch, r)), now, complete = true)
            val s = AutoTdp.shown(AutoTdp.window(last, read, 60, 5.0)?.sample)
            last = read
            shown += s?.let { "%.0f".format(it.fps) } ?: "-"
        }
        assertEquals(listOf("-", "60", "-", "60", "60"), shown)
        // A window with no frame is "—", never 0.
        assertNull(AutoTdp.shown(FrameSample(0.0, 0, 0)))
    }

    @Test fun aGameStillOnAnotherScreenIsNoChange() {
        // Pocket DS: a tap on the bottom launcher moves focus, the game stays on the top screen.
        val g = FrontGrace()
        val launcher = "com.ayaneo.gamewindow"
        val dolphin = "org.dolphinemu.dolphinemu"
        g.apply(listOf(dolphin, launcher), 0) { it == launcher }
        assertEquals(listOf(launcher, dolphin), g.apply(listOf(launcher, dolphin), 2000) { it == launcher })
    }

    @Test fun readsTheAppInFrontOfEveryDisplay() {
        // Pocket DS with Dolphin on the top screen after a tap on the bottom one: focus moved down.
        val out = """
            fg|      topResumedActivity=ActivityRecord{86e8160 u0 com.ayaneo.gamewindow/.ui.global.SecondaryLauncherActivity} t15}
            fg|    topResumedActivity=ActivityRecord{e9dd479 u0 org.dolphinemu.dolphinemu/.ui.main.MainActivity} t19}
        """.trimIndent()
        val inFront = ClockPlan.inFront(out)
        assertEquals(listOf("com.ayaneo.gamewindow", "org.dolphinemu.dolphinemu"), inFront)
        // The game with a profile wins over the focused bottom-screen launcher.
        val games = setOf("org.dolphinemu.dolphinemu")
        assertEquals("org.dolphinemu.dolphinemu", inFront.firstOrNull { it in games })
    }

    @Test fun parsesForegroundActivity() {
        assertEquals(
            "com.ayaneo.home",
            ClockPlan.parseForeground("fg|      topResumedActivity=ActivityRecord{6959961 u0 com.ayaneo.home/.ui.main.MainActivity} t227}"),
        )
        assertNull(ClockPlan.parseForeground("fg|"))
    }

    @Test fun picksTheUsefulThermalZonesOnce() {
        val zones = Telemetry.parseZones(
            """
            /sys/class/thermal/thermal_zone0/type:cpu-0-1
            /sys/class/thermal/thermal_zone1/type:cpuss-0
            /sys/class/thermal/thermal_zone2/type:gpuss-3
            /sys/class/thermal/thermal_zone3/type:skin-msm-therm
            /sys/class/thermal/thermal_zone4/type:tof-therm
            """.trimIndent(),
        )
        assertEquals(listOf("cpu-0-1", "cpuss-0", "gpuss-3", "skin-msm-therm"), zones.map { it.type })
        assertEquals("/sys/class/thermal/thermal_zone3/temp", zones.last().tempPath)
    }

    @Test fun parsesTelemetryFromOneGrep() {
        val zones = Telemetry.parseZones(
            "/sys/class/thermal/thermal_zone0/type:cpu-0-1\n/sys/class/thermal/thermal_zone2/type:gpuss-3\n" +
                "/sys/class/thermal/thermal_zone3/type:skin-msm-therm",
        )
        val t = Telemetry.parse(
            """
            /sys/devices/system/cpu/cpufreq/policy7/scaling_cur_freq:1593600
            /sys/devices/system/cpu/cpufreq/policy7/scaling_max_freq:1593600
            /sys/class/kgsl/kgsl-3d0/gpuclk:220000000
            /sys/class/kgsl/kgsl-3d0/max_gpuclk:680000000
            /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage:12 %
            /sys/class/kgsl/kgsl-3d0/thermal_pwrlevel:6
            /sys/class/power_supply/battery/status:Discharging
            /sys/class/power_supply/battery/current_now:-1200000
            /sys/class/power_supply/battery/voltage_now:3880000
            /sys/class/power_supply/battery/charge_counter:3000000
            /sys/class/hwmon/hwmon9/fan1_input:908
            /sys/class/thermal/thermal_zone0/temp:43000
            /sys/class/thermal/thermal_zone2/temp:37800
            /sys/class/thermal/thermal_zone3/temp:37891
            """.trimIndent(),
            zones,
        )
        assertEquals(1593, t.cpuMhz[7])
        assertEquals(680, t.gpuCapMhz)
        assertEquals(12, t.gpuBusy)
        assertEquals(6, t.gpuThermalLevel)
        assertEquals(43f, t.cpuTemp)
        assertEquals(37.8f, t.gpuTemp!!, 0.01f)
        assertEquals(37.891f, t.skinTemp!!, 0.01f)
        assertEquals(4.66f, t.watts!!, 0.01f)
        assertEquals(150, t.batteryMinutes) // 3000 mAh at 1200 mA
        assertEquals(908, t.fanRpm)
        assertNull(Telemetry.parse("/sys/class/power_supply/battery/status:Charging", zones).watts)
    }

    @Test
    fun aGamesLastWarningShowsOnItsOwnProfileOrOnDefault() {
        val profiles = setOf("org.ppsspp.ppsspp")
        assertTrue(lastSeenBelongs("org.ppsspp.ppsspp", "org.ppsspp.ppsspp", profiles))
        assertFalse(lastSeenBelongs(null, "org.ppsspp.ppsspp", profiles)) // it has its own profile
        assertTrue(lastSeenBelongs(null, "com.other.game", profiles)) // played under Default
        assertFalse(lastSeenBelongs("org.ppsspp.ppsspp", "com.other.game", profiles))
        assertFalse(lastSeenBelongs(null, null, profiles))
    }

    @Test
    fun thePickedPerformanceItemSurvivesASaveAndRestore() {
        val items = listOf(
            PerfItem.Profile(null), PerfItem.Profile("org.ppsspp.ppsspp"), PerfItem.Profile("com.droiddeck.launcher/TheKnightWitch.exe"),
            PerfItem.AddGame, PerfItem.Overlay, PerfItem.Live, PerfItem.Rec,
        )
        items.forEach { assertEquals(it, perfItem(it.code())) }
    }

    @Test
    fun overlayTileCyclesTheLevelOfTheGameInFrontOnly() {
        val game = "com.droiddeck.launcher/TheKnightWitch.exe"
        val other = "com.other.game"
        val s = TdpSettings(overlay = OverlayMode.COMPACT, games = mapOf(game to ClockCaps(), other to ClockCaps()))
        assertEquals(OverlayMode.COMPACT, s.overlayFor(game)) // follows the global one
        val levels = generateSequence(s) { it.nextOverlay(game) }.take(5).map { it.overlayFor(game) }.toList()
        assertEquals(listOf(OverlayMode.COMPACT, OverlayMode.FULL, OverlayMode.OFF, OverlayMode.MINI, OverlayMode.COMPACT), levels)
        assertEquals(OverlayMode.COMPACT, s.nextOverlay(game).overlayFor(other))
        // The game alone shows it: the service still has work.
        val alone = TdpSettings(games = mapOf(game to ClockCaps())).nextOverlay(game)
        assertEquals(OverlayMode.MINI, alone.overlayFor(game))
        // Move mode shows the game's level, and something to move when it has none.
        assertEquals(OverlayMode.MINI, TdpService.moveLevel(alone, game))
        assertEquals(OverlayMode.COMPACT, TdpService.moveLevel(alone, null))
        assertTrue(alone.anyOverlay && alone.serviceNeeded)
        // No profile in front: the global level.
        assertEquals(OverlayMode.MINI, TdpSettings().nextOverlay(null).overlay)
    }

    @Test
    fun overlayStartsAtTheBottomRightOnTheDsOnly() {
        val s = TdpSettings()
        for (landscape in listOf(true, false)) {
            assertEquals(OverlayPosition(OverlayAnchor.BOTTOM_END), s.overlaySpot(landscape, dual = true))
            assertEquals(OverlayPosition(OverlayAnchor.TOP_START), s.overlaySpot(landscape, dual = false))
        }
        // A saved spot wins, on its own orientation.
        val spot = OverlayPosition(OverlayAnchor.TOP_END, dx = -0.1f)
        val moved = s.withOverlayPosition(landscape = true, spot)
        assertEquals(spot, moved.overlaySpot(landscape = true, dual = true))
        assertEquals(OverlayPosition(OverlayAnchor.BOTTOM_END), moved.overlaySpot(landscape = false, dual = true))
        // So does a corner picked in an old version.
        assertEquals(OverlayAnchor.BOTTOM_START, s.copy(overlayCorner = OverlayCorner.BOTTOM_START).overlaySpot(landscape = true, dual = true).anchor)
    }

    @Test
    fun overlaySnapsToAnchorsAndKeepsTheAnchoredEdge() {
        // 1000×500 screen, 12 px margin, a 170×30 overlay.
        fun at(p: OverlayPosition, w: Int = 170, h: Int = 30) = OverlayPlace.topLeft(p, 1000, 500, w, h, 12)
        assertEquals(12 to 12, at(OverlayPosition()))
        assertEquals(818 to 12, at(OverlayPosition(OverlayAnchor.TOP_END)))
        // Full at the top right grows left and down; the right edge stays.
        assertEquals(658 to 12, at(OverlayPosition(OverlayAnchor.TOP_END), 330, 150))
        assertEquals(415 to 458, at(OverlayPosition(OverlayAnchor.BOTTOM_MIDDLE)))
        // Never off the screen, nor into the margins.
        assertEquals(818 to 12, at(OverlayPosition(OverlayAnchor.TOP_END, dx = 0.5f, dy = -0.5f)))
        // A free spot near the right edge: grown, it is pulled back inside the margin.
        assertEquals(500 to 100, at(OverlayPosition(dx = 0.488f, dy = 0.176f)))
        assertEquals(658 to 100, at(OverlayPosition(dx = 0.65f, dy = 0.176f), 330, 150))
        // Wider than the screen inside the margins: still on the screen.
        assertEquals(0 to 0, at(OverlayPosition(OverlayAnchor.BOTTOM_END), 1000, 500))
        // Released 20 px from the top right corner: snapped; 100 px away: a free spot from that anchor.
        assertEquals(OverlayPosition(OverlayAnchor.TOP_END), OverlayPlace.position(800, 24, 1000, 500, 170, 30, 12, 24))
        val free = OverlayPlace.position(718, 112, 1000, 500, 170, 30, 12, 24)
        assertEquals(OverlayAnchor.TOP_END, free.anchor)
        assertEquals(718 to 112, at(free))
    }

    @Test
    fun overlaySizeStepsBetween70And130() {
        assertEquals(100, TdpSettings().overlayScale)
        assertEquals(listOf(70, 70, 80, 80, 130, 130), listOf(10, 74, 75, 84, 129, 400).map(OverlaySize::clamp))
        assertEquals(110, OverlaySize.step(100, 1))
        assertEquals(90, OverlaySize.step(100, -1))
        assertEquals(130, OverlaySize.step(130, 1))
        assertEquals(70, OverlaySize.step(70, -1))
        // Off-step stored value: back on a step first.
        assertEquals(90, OverlaySize.step(83, 1))
    }

    @Test
    fun overlayGreyLabelsNeverUnder9Sp() {
        assertEquals(11f, OverlaySize.unitSp(1f), 0.001f)
        assertEquals(14.3f, OverlaySize.unitSp(1.3f), 0.001f)
        assertEquals(9f, OverlaySize.unitSp(0.8f), 0.001f)
        assertEquals(9f, OverlaySize.unitSp(0.7f), 0.001f)
    }

    @Test
    fun overlayDrawsAtTheLargestSizeThatFits() {
        // Full is 356×122 dp at 100 %: 463×159 at 130 %. Portrait 427×640 dp, 12 dp margins.
        val portrait = OverlaySize.fit(1.3f, 463, 159, 427, 640, 12)
        assertEquals(113, (portrait * 100).roundToInt())
        // Landscape 640×427 (Micro Classic) fits as asked.
        assertEquals(1.3f, OverlaySize.fit(1.3f, 463, 159, 640, 427, 12), 0f)
        // Too tall: the height decides.
        assertEquals(0.5f, OverlaySize.fit(1f, 100, 452, 640, 250, 12), 0.001f)
    }

    @Test
    fun autoTdpTileCyclesTheModeOfTheProfileInFront() {
        val game = "com.game"
        val s = TdpSettings(games = mapOf(game to ClockCaps(autoFps = 60)))
        val styles = generateSequence(s) { it.nextAutoStyle(game) }.take(4).map { it.capsFor(game).autoStyle }.toList()
        assertEquals(listOf(AutoStyle.MODERATE, AutoStyle.AGGRESSIVE, AutoStyle.CONSERVATIVE, AutoStyle.MODERATE), styles)
        assertEquals(AutoStyle.MODERATE, s.nextAutoStyle(game).default.autoStyle) // default untouched
        // Without a profile, the default caps.
        assertEquals(AutoStyle.AGGRESSIVE, s.nextAutoStyle(null).default.autoStyle)
    }

    @Test
    fun hotIsTheThrottlingTripMostZonesShare() {
        // Pocket Vert: most zones throttle from 95 °C; the vendor's thermal service keeps a 70 °C
        // notification trip on a few, and 125 °C is every zone's cap.
        val z = "/sys/class/thermal/thermal_zone"
        val zones = Telemetry.withTrips(
            Telemetry.parseZones(
                listOf("${z}30/type:cpu-1-1", "${z}29/type:cpu-1-0", "${z}38/type:gpuss-0", "${z}39/type:gpuss-1", "${z}80/type:skin-msm-therm")
                    .joinToString("\n"),
            ),
            listOf(
                "${z}30/trip_point_0_type:passive", "${z}30/trip_point_0_temp:70000",
                "${z}30/trip_point_1_type:passive", "${z}30/trip_point_1_temp:125000",
                "${z}29/trip_point_0_type:passive", "${z}29/trip_point_0_temp:115000",
                "${z}29/trip_point_1_type:passive", "${z}29/trip_point_1_temp:95000",
                "${z}29/trip_point_2_type:critical", "${z}29/trip_point_2_temp:60000",
                "${z}38/trip_point_0_type:passive", "${z}38/trip_point_0_temp:95000",
                "${z}39/trip_point_0_type:passive", "${z}39/trip_point_0_temp:95000",
            ).joinToString("\n"),
        )
        assertEquals(listOf(95f, 95f, 95f, 95f, null), zones.map { it.hotC })
        fun hot(vararg temps: Pair<Int, Int>) = Telemetry.parse(temps.joinToString("\n") { (n, t) -> "$z$n/temp:$t" }, zones).hot
        assertFalse(hot(30 to 80000, 29 to 90000))
        assertTrue(hot(38 to 96000))
        assertFalse(hot(80 to 99000)) // skin never counts
        // No trips read: the fallback.
        val unread = Telemetry.withTrips(zones.map { it.copy(hotC = null) }, "")
        assertTrue(Telemetry.parse("${z}29/temp:96000", unread).hot)
        assertFalse(Telemetry.parse("${z}29/temp:94000", unread).hot)
    }

    @Test
    fun onTheChargerClockLimitsAndAutoTdpStepAside() {
        val game = ClockCaps(cpu = mapOf(7 to 2131200), gpuLevel = 3, autoFps = 60, refreshHz = 60, fan = com.brumeh.pocketnuts.tdp.FanMode.QUIET)
        val s = TdpSettings(chargerFree = true, games = mapOf("g" to game))
        assertEquals(game, s.effectiveCaps("g", plugged = false))
        assertEquals(ClockCaps(refreshHz = 60, fan = com.brumeh.pocketnuts.tdp.FanMode.QUIET), s.effectiveCaps("g", plugged = true))
        assertEquals(game, s.copy(chargerFree = false).effectiveCaps("g", plugged = true))
    }

    @Test
    fun findsTheGameUnderTheQuickPanel() {
        val stack = listOf(
            "    * Hist  #0: ActivityRecord{b64af6 u0 com.brumeh.pocketnuts/.tdp.QuickPanelActivity t315}",
            "    mLastPausedActivity: ActivityRecord{d7e6e95 u0 com.retroarch.aarch64/com.retroarch.browser.retroactivity.RetroActivityFuture t312}",
            "    * Hist  #0: ActivityRecord{d7e6e95 u0 com.retroarch.aarch64/com.retroarch.browser.retroactivity.RetroActivityFuture t312}",
            "      * Hist  #0: ActivityRecord{1a61d1c u0 com.ayaneo.home/.ui.main.MainActivity t310}",
        ).joinToString("\n")
        assertEquals("com.retroarch.aarch64", ClockPlan.appBehind(stack, "com.brumeh.pocketnuts", setOf("com.ayaneo.home")))
        // Only the launcher behind: no game.
        assertNull(ClockPlan.appBehind(stack.lines().filterNot { "retroarch" in it }.joinToString("\n"), "com.brumeh.pocketnuts", setOf("com.ayaneo.home")))
        // Pocket MICRO 2: the launcher is in front, an app further down is in the background.
        val home = listOf(
            "      * Hist  #0: ActivityRecord{9d4afad u0 com.ayaneo.home/.ui.main.LauncherActivity} t187}",
            "    * Hist  #0: ActivityRecord{664cd79 u0 com.google.android.gms/.octarine.ui.OctarineActivity} t190}",
        ).joinToString("\n")
        assertNull(ClockPlan.appBehind(home, "com.brumeh.pocketnuts", setOf("com.ayaneo.home")))
        // Android 11 (Pocket Air Mini): one space before the #.
        val a11 = "      * Hist #0: ActivityRecord{52d5e1d u0 org.ppsspp.ppsspp/.PpssppActivity t205}"
        assertEquals("org.ppsspp.ppsspp", ClockPlan.appBehind(a11, "com.brumeh.pocketnuts", setOf("com.ayaneo.home")))
    }
}
