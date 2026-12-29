package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.HardwareProbe
import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.device.PresetSpec
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.ClockPlan
import com.brumeh.pocketnuts.tdp.ControlState
import com.brumeh.pocketnuts.tdp.ModeTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What clock control gives back is what AYANEO's mode in force says, also where that is a cluster's top regular step under its boost. */
class ModeLimitsTest {
    private val p3 = ClockPlan.cpuMaxPath(3)
    private val p7 = ClockPlan.cpuMaxPath(7)

    private fun cpu(id: Int, cpus: String, max: Int, avail: String) = "cpu|id=$id|cpus=$cpus|gov=performance|hwmin=307200|hwmax=$max|curmin=307200|curmax=$max|avail=$avail"

    private val dmg = HardwareProbe.parse(
        listOf(cpu(0, "0 1 2", 2016000, "307200 1209600 2016000"), cpu(3, "3 4 5 6", 2803200, "499200 1708800 2227200 2707200"), cpu(7, "7", 3360000, "595200 1132800 1593600 2592000 2956800")).joinToString("\n"),
    )
    private val gaming = mapOf(0 to 2016000, 3 to 2707200, 7 to 1593600)
    private val max = gaming + (7 to 2956800)
    private val balanced = mapOf(0 to 1612800, 3 to 2227200, 7 to 1132800)

    /** The control loop's own steps over nodes that take what is written. [file]: the mode's values, null when they cannot be read. */
    private inner class Device(val hw: HardwareSnapshot, vararg nodes: Pair<Int, Int>, val preset: PresetSpec? = null, var state: ControlState = ControlState()) {
        val nodes = nodes.associate { (id, v) -> ClockPlan.cpuMaxPath(id) to "$v" }.toMutableMap()
        private var floor: Map<String, String> = emptyMap()

        private fun read(file: Map<Int, Int>?, governor: String) { floor = ClockPlan.floor(hw, file, governor, hasModeFile = true) }

        /** AYANEO switches its mode: every node gets the mode's value. */
        fun mode(file: Map<Int, Int>) = file.forEach { (id, v) -> nodes[ClockPlan.cpuMaxPath(id)] = "$v" }

        fun cycle(file: Map<Int, Int>?, caps: ClockCaps = ClockCaps(), governor: String = "performance") {
            read(file, governor)
            val before = ClockPlan.sanitized(state.takeIf { it.system.isNotEmpty() } ?: ClockPlan.initialState(hw, nodes, preset), floor)
            val step = ClockPlan.step(caps, before, nodes, emptyList(), governor, if (file != null) floor else emptyMap())
            nodes += step.writes
            state = step.state
        }

        /** What the watchdog writes if the app dies after the last cycle. */
        fun watchdog(): String = ClockPlan.release(state, floor).let { ClockPlan.writeScript(it, state.system, hw.cpu.map { p -> p.id }) }

        fun stop(file: Map<Int, Int>?, governor: String = "performance") {
            read(file, governor)
            nodes += ClockPlan.release(state, floor)
            state = ControlState()
        }
    }

    private fun Device.is7(what: String, v: Int) = assertEquals(what, "$v", nodes[p7])

    private val cut = ClockCaps(cpu = mapOf(3 to 1708800, 7 to 1132800))

    /** Start, cap, lift, cap, stop, and the watchdog on the way: always [top]. */
    private fun keeps(d: Device, file: Map<Int, Int>, top: Int) {
        d.mode(file)
        d.cycle(file)
        d.is7("start", top)
        d.cycle(file, ClockCaps(cpu = mapOf(7 to 1132800)))
        d.is7("cap", 1132800)
        assertTrue(d.watchdog(), "echo $top > $p7" in d.watchdog())
        d.cycle(file)
        d.is7("lifted", top)
        d.cycle(file, cut)
        d.stop(file)
        d.is7("stopped", top)
        file[3]?.let { assertEquals("$it", d.nodes[p3]) }
    }

    @Test fun dmgInMax() = keeps(Device(dmg, 0 to 0, 3 to 0, 7 to 0, preset = PresetSpec(gaming)), max, 2956800)

    @Test fun dmgInGaming() = keeps(Device(dmg, 0 to 0, 3 to 0, 7 to 0, preset = PresetSpec(gaming)), gaming, 1593600)

    @Test fun vertInMax() {
        val vert = HardwareProbe.parse(cpu(7, "7", 3187200, "1132800 2496000 2995200"))
        keeps(Device(vert, 7 to 0), mapOf(7 to 2995200), 2995200)
    }

    /** The table can be edited in AYANEO's app: any value, also the middle cores' top step while Gaming sets less. */
    @Test fun anEditedTable() {
        keeps(Device(dmg, 0 to 0, 3 to 0, 7 to 0), max + (7 to 2592000), 2592000)
        val edited = Device(dmg, 0 to 0, 3 to 0, 7 to 0, preset = PresetSpec(gaming + (3 to 2227200)))
        keeps(edited, max, 2956800)
        assertEquals("2707200", edited.nodes[p3])
        keeps(edited, gaming + (3 to 2227200), 1593600)
        assertEquals("2227200", edited.nodes[p3])
    }

    private val s2 = HardwareProbe.parse(cpu(7, "7", 3302400, "480000 1132800 2112000 2246400 3052800"))

    /** Pocket S2 Pro: every mode but Streaming sets the boost top, and the node can read the top regular step. */
    @Test fun s2ProIsStillLiftedToItsMode() {
        val file = mapOf(7 to 3302400)
        for (reading in listOf(3052800, 3302400)) {
            val d = Device(s2, 7 to reading)
            d.cycle(file, ClockCaps(cpu = mapOf(7 to 2246400)))
            assertTrue(d.watchdog(), "echo 3302400 > $p7" in d.watchdog())
            d.cycle(file)
            d.is7("lifted from $reading", 3302400)
            d.stop(file)
            d.is7("stopped from $reading", 3302400)
        }
        // Not touched at all, and stopped: never less than the file's value.
        Device(s2, 7 to 3052800).also { it.cycle(file); it.stop(file) }.is7("no cap", 3302400)
        keeps(Device(s2, 7 to 0), file, 3302400)
        keeps(Device(s2, 7 to 0), mapOf(7 to 2112000), 2112000)
    }

    /** The mode changed while a cap is held: what is given back is the new mode's, though Gaming and Max share the governor. */
    @Test fun theModeChangesUnderACap() {
        val modes = listOf(max to "performance", gaming to "performance", balanced to "walt")
        for ((from, g1) in modes) for ((to, g2) in modes) {
            fun held() = Device(dmg, 0 to 0, 3 to 0, 7 to 0, preset = PresetSpec(gaming)).apply {
                mode(from)
                cycle(from, cut, g1)
                mode(to)
            }
            val stopped = held().apply { cycle(to, cut, g2); assertTrue(watchdog(), "echo ${to[7]} > $p7" in watchdog()); stop(to, g2) }
            stopped.is7("$from to $to", to.getValue(7))
            assertEquals("${to[3]}", stopped.nodes[p3])
            // Stopped before a cycle saw the change: the stop reads the mode itself.
            held().apply { stop(to, g2) }.is7("$from to $to, no cycle", to.getValue(7))
            held().apply { cycle(to, governor = g2) }.is7("$from to $to, cap lifted", to.getValue(7))
        }
    }

    /** Between the change and the next cycle the watchdog still has the mode before. */
    @Test fun theWatchdogIsAsFreshAsTheLastCycle() {
        val d = Device(dmg, 0 to 0, 3 to 0, 7 to 0).apply { mode(max); cycle(max, cut); mode(gaming) }
        assertTrue(d.watchdog(), "echo 2956800 > $p7" in d.watchdog())
    }

    /** An older version saved and wrote the boost top: the first cycle, or a stop before any, puts the mode's value back. */
    @Test fun anOlderVersionsBoostTopHeals() {
        val saved = ControlState(mapOf(ClockPlan.cpuMaxPath(0) to "2016000", p3 to "2707200", p7 to "3360000"), governor = "performance")
        for (state in listOf(saved, saved.copy(ours = mapOf(p7 to "1132800")))) for (reading in listOf(3360000, 1132800, 2956800)) {
            fun old() = Device(dmg, 0 to 2016000, 3 to 2707200, 7 to reading, state = state)
            old().apply { cycle(max) }.is7("cycle", 2956800)
            old().apply { stop(max) }.is7("stop", 2956800)
            old().apply { cycle(max, cut); cycle(max, cut); stop(max) }.is7("cap and stop", 2956800)
        }
        // Nothing saved: the node alone still has it.
        Device(dmg, 0 to 2016000, 3 to 2707200, 7 to 3360000).apply { cycle(max); stop(max) }.is7("not saved", 2956800)
    }

    /** The saved state is gone while the node has our own cap: the mode's value all the same. */
    @Test fun aLostStateWithOurCapOnTheNode() {
        val d = Device(dmg, 0 to 2016000, 3 to 1708800, 7 to 1132800)
        d.cycle(max, cut)
        d.stop(max)
        d.is7("stopped", 2956800)
        assertEquals("2707200", d.nodes[p3])
    }

    /** Without the mode's values nothing changes: the top regular step is taken for a momentary limit, but for Gaming's. */
    @Test fun anUnreadableFileIsAsBefore() {
        val d = Device(dmg, 0 to 2016000, 3 to 2707200, 7 to 2956800, preset = PresetSpec(gaming))
        d.cycle(null, cut)
        d.stop(null)
        d.is7("lifted", 3360000)
        assertEquals("2707200", d.nodes[p3])
        // A raised node is followed, a lower one is not.
        val up = Device(dmg, 0 to 2016000, 3 to 2707200, 7 to 1593600).apply { cycle(null); nodes[p7] = "2592000"; cycle(null, cut); stop(null) }
        up.is7("raised", 2592000)
        val down = Device(dmg, 0 to 2016000, 3 to 2707200, 7 to 2592000).apply { cycle(null); nodes[p7] = "1593600"; cycle(null, cut); stop(null) }
        down.is7("lowered", 2592000)
    }

    /** A value the cluster cannot have is never written; the cores with a good one keep it. */
    @Test fun aSenselessTableIsLikeNoTable() {
        for (bad in listOf(0, 2956, 33600000)) {
            val file = max + (7 to bad)
            assertEquals(setOf(ClockPlan.cpuMaxPath(0), p3), ClockPlan.floor(dmg, file, "performance", hasModeFile = true).keys)
            val d = Device(dmg, 0 to 2016000, 3 to 2707200, 7 to 1593600)
            d.cycle(file, cut)
            assertFalse(d.watchdog(), "echo $bad > " in d.watchdog())
            d.stop(file)
            d.is7("$bad", 1593600)
            assertEquals("2707200", d.nodes[p3])
        }
    }

    @Test fun anEditedFileIsReadAgainInTheSameMode() {
        val t = ModeTracker()
        assertTrue(t.stale("4", "performance", "100"))
        t.read("4", "performance", max, "100")
        assertFalse(t.stale("4", "performance", "100"))
        assertTrue(t.stale("4", "performance", "101"))
    }
}
