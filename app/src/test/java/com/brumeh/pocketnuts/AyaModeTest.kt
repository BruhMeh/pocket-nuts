package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.PresetSpec
import com.brumeh.pocketnuts.tdp.AyaMode
import com.brumeh.pocketnuts.tdp.AyaModeClocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AyaModeTest {
    // Shape of AYANEO's /sdcard/.aya/aya_performance_mode_v*.config (two cpus per mode kept short).
    private val file = """{"currentMode":1,"modeConfigurations":{"0":{"cpuFrequencies":[{"cpuId":0,"selectedFrequency":875000},{"cpuId":6,"selectedFrequency":1002000}],"fanMode":"FAN_MODE_OFF"},"1":{"cpuFrequencies":[{"cpuId":0,"selectedFrequency":2000000},{"cpuId":6,"selectedFrequency":2050000}],"cpuSchedulerMode":"BALANCED","gpuFrequency":{"isFixed":false,"maxFrequency":806000,"minFrequency":270000}}}}"""

    @Test fun capsLowerOnlyTheCurrentModeAndKeepTheRest() {
        val e = AyaMode.withCaps(file, mapOf(0 to 1500000, 6 to 3000000))!!
        assertEquals("1", e.mode)
        assertEquals(mapOf(0 to 2000000, 6 to 2050000), e.original)
        // A cap above the user's value never raises it.
        assertEquals(mapOf(0 to 1500000, 6 to 2050000), e.wrote)
        assertTrue(e.text.contains("""{"cpuId":0,"selectedFrequency":1500000}"""))
        assertTrue(e.text.contains("""{"cpuId":0,"selectedFrequency":875000}"""))
        assertTrue(e.text.contains(""""gpuFrequency":{"isFixed":false,"maxFrequency":806000,"minFrequency":270000}"""))
    }

    @Test fun restorePutsBackOnlyWhatStillHoldsOurValue() {
        val e = AyaMode.withCaps(file, mapOf(0 to 1500000, 6 to 1530000))!!
        assertEquals(file, AyaMode.restore(e.text, e))
        // The user saved cpu6 in AyaSettings meanwhile: that value stays.
        val saved = e.text.replace(""""cpuId":6,"selectedFrequency":1530000""", """"cpuId":6,"selectedFrequency":1800000""")
        val back = AyaMode.restore(saved, e)!!
        assertTrue(back.contains(""""cpuId":0,"selectedFrequency":2000000"""))
        assertTrue(back.contains(""""cpuId":6,"selectedFrequency":1800000"""))
        assertNull(AyaMode.restore(file, e))
    }

    @Test fun unexpectedFileIsLeftAlone() {
        assertNull(AyaMode.withCaps("""{"currentMode":7,"modeConfigurations":{}}""", mapOf(0 to 1)))
        assertNull(AyaMode.withCaps("not json", mapOf(0 to 1)))
    }

    @Test fun capsSurviveTheirStoredForm() {
        val caps = mapOf(0 to 1500000, 6 to 1530000)
        assertEquals(caps, AyaMode.decodeCaps(AyaMode.encodeCaps(caps)))
        assertEquals(emptyMap<Int, Int>(), AyaMode.decodeCaps(""))
    }

    @Test fun gamingIsModeThreeWithTheGpuInMhz() {
        // DMG (v10): mode 3, GPU max in kHz.
        val dmg = """{"currentMode":4,"modeConfigurations":{"3":{"cpuFrequencies":[{"cpuId":0,"selectedFrequency":2016000},{"cpuId":3,"selectedFrequency":2707200},{"cpuId":7,"selectedFrequency":1593600}],"gpuFrequency":{"maxFrequency":680000,"minFrequency":124800}},"4":{"cpuFrequencies":[{"cpuId":7,"selectedFrequency":2956800}]}}}"""
        assertEquals(PresetSpec(mapOf(0 to 2016000, 3 to 2707200, 7 to 1593600), 680), AyaMode.gamingSpec(dmg))
        // MICRO 2 writes the GPU in Hz.
        val micro2 = """{"modeConfigurations":{"3":{"cpuFrequencies":[{"cpuId":0,"selectedFrequency":1804800}],"gpuFrequency":{"maxFrequency":587000000}}}}"""
        assertEquals(587, AyaMode.gamingSpec(micro2)!!.gpuMhz)
        // No mode 3, or not AYANEO's format.
        assertNull(AyaMode.gamingSpec(file))
        assertNull(AyaMode.gamingSpec("not json"))
    }

    /**
     * Restarting Home makes Android drop its accessibility service (the AYANEO/Konkr button): the script
     * puts back exactly what was there. `settings` and `am` are stubs on files; Android's removal comes
     * [delay] after the force-stop, and [meanwhile] stands for another app changing the list then.
     */
    private fun restart(before: String, enabled: String = "1", delay: String = "0.5", removes: Boolean = true, meanwhile: String? = null): Triple<String, String, Int> {
        org.junit.Assume.assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("a11y").toFile()
        val d = dir.path.replace('\\', '/')
        java.io.File(dir, "list").writeText(before)
        java.io.File(dir, "en").writeText(enabled)
        val after = before.split(':').filterNot { it.startsWith("com.ayaneo.home/") }.let { kept -> (kept + listOfNotNull(meanwhile)).filter { it.isNotEmpty() && it != "null" } }
        val dropped = if (after.isEmpty()) "" else after.joinToString(":")
        val script = """
            settings() {
              case "${'$'}1 ${'$'}3" in
                "get enabled_accessibility_services") cat $d/list ;;
                "get accessibility_enabled") cat $d/en ;;
                "put enabled_accessibility_services") echo "${'$'}4" > $d/list; echo put >> $d/puts ;;
                "put accessibility_enabled") echo "${'$'}4" > $d/en ;;
              esac
            }
            am() {
              if [ "${'$'}1" = force-stop ]; then
                ${if (removes) "( sleep $delay; echo '${dropped.ifEmpty { "null" }}' > $d/list; [ -z '$dropped' ] && echo 0 > $d/en ) &" else ":"}
              fi
              true
            }
            ${AyaModeClocks.RESTART_HOME}
            wait
        """.trimIndent()
        val f = java.io.File.createTempFile("restart", ".sh").apply { writeText(script) }
        ProcessBuilder("sh", f.path).redirectErrorStream(true).start().waitFor()
        f.delete()
        val out = Triple(java.io.File(dir, "list").readText().trim(), java.io.File(dir, "en").readText().trim(), java.io.File(dir, "puts").takeIf { it.exists() }?.readLines()?.size ?: 0)
        dir.deleteRecursively()
        return out
    }

    private val button = "com.ayaneo.home/com.ayaneo.gamewindow.service.WindowKeyEventService"
    private val ours = "com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService"

    @Test fun restartingHomeGivesItsAccessibilityServiceBack() {
        // KPA: AYANEO's button service and our own; ours stays, AYANEO's comes back after Android removed it.
        assertEquals(Triple("$ours:$button", "1", 1), restart("$button:$ours"))
        // PAM: AYANEO's alone; Android also turned accessibility off with the empty list.
        assertEquals(Triple(button, "1", 1), restart(button))
        // Off before (the user's choice, or already lost): nothing is written.
        assertEquals(Triple("null", "0", 0), restart("null", enabled = "0"))
        assertEquals(Triple(ours, "1", 0), restart(ours))
        // Another app turned on while Home restarted: kept, AYANEO's added once.
        assertEquals(Triple("$ours:org.example.reader/.Service:$button", "1", 1), restart("$button:$ours", meanwhile = "org.example.reader/.Service"))
        // Android never removed it: after ~3 s the list is written as it is, no duplicate.
        assertEquals(Triple("$button:$ours", "1", 1), restart("$button:$ours", removes = false))
    }

    @Test fun restartingHomeIsTheSameScriptForCapsAndTheWatchdog() {
        val s = AyaModeClocks.RESTART_HOME
        assertTrue(s.indexOf("settings get secure enabled_accessibility_services") < s.indexOf("am force-stop com.ayaneo.home"))
        assertTrue("am startservice -n com.ayaneo.home/com.ayaneo.gamewindow.service.NotificationService" in s)
        assertTrue(s.trimEnd().endsWith("true"))
    }

    /** [AyaModeClocks.REPAIR_BUTTON] against stubs: the list and whether Home declares the service. */
    private fun repair(before: String, homeHasIt: Boolean = true): Pair<String, String> {
        org.junit.Assume.assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("repair").toFile()
        val d = dir.path.replace('\\', '/')
        java.io.File(dir, "list").writeText(before)
        java.io.File(dir, "en").writeText("0")
        val script = """
            settings() {
              case "${'$'}1 ${'$'}3" in
                "get enabled_accessibility_services") cat $d/list ;;
                "put enabled_accessibility_services") echo "${'$'}4" > $d/list ;;
                "put accessibility_enabled") echo "${'$'}4" > $d/en ;;
              esac
            }
            dumpsys() { ${if (homeHasIt) "echo '  com.ayaneo.gamewindow.service.WindowKeyEventService'" else "echo '  something else'"}; }
            ${AyaModeClocks.REPAIR_BUTTON}
            echo rc=${'$'}?
        """.trimIndent()
        val f = java.io.File.createTempFile("repair", ".sh").apply { writeText(script) }
        val out = ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        f.delete()
        assertTrue(out, "rc=0" in out)
        val r = java.io.File(dir, "list").readText().trim() to java.io.File(dir, "en").readText().trim()
        dir.deleteRecursively()
        return r
    }

    @Test fun theButtonLostToOlderVersionsComesBackOnce() {
        // Lost: added back after the other entries, accessibility on.
        assertEquals("$ours:$button" to "1", repair(ours))
        assertEquals(button to "1", repair("null"))
        // Already there, or Home has no such service on this firmware: nothing written.
        assertEquals("$button:$ours" to "0", repair("$button:$ours"))
        assertEquals(ours to "0", repair(ours, homeHasIt = false))
        assertEquals(button, AyaModeClocks.BUTTON)
    }

    @Test fun theRepairRunsOnlyWhereAnEarlierVersionRestartedHome() {
        // The prefs file as 0.9.0 to 0.9.12 leave it: after caps were handed back ("applied" empty), with caps on, never used.
        assertTrue(AyaModeClocks.restartedHome(mapOf("applied" to "", "boot" to 12)))
        assertTrue(AyaModeClocks.restartedHome(mapOf("applied" to "0:1800000,4:2000000", "boot" to 12)))
        assertFalse(AyaModeClocks.restartedHome(emptyMap<String, Any>()))
        // Done only once the settings read again show the button listed, or the firmware has none.
        assertTrue(AyaModeClocks.repaired("repaired_list=$ours:$button\nrepaired_enabled=1"))
        assertTrue(AyaModeClocks.repaired("repaired=absent"))
        assertFalse(AyaModeClocks.repaired("repaired_list=$ours\nrepaired_enabled=1"))
        assertFalse(AyaModeClocks.repaired(""))
    }

    @Test fun aFreshInstallIsMarkedDoneWithoutAccessBeforeItsOwnCapsCount() {
        val step = AyaModeClocks.Companion::repairStep
        var asked = false
        // Never restarted by an earlier version: done at once, the shell not even asked.
        assertEquals(AyaModeClocks.Companion.Repair.MARK_DONE, step(false, false) { asked = true; false })
        assertFalse(asked)
        // Restarted before: runs when the shell answers, else waits (no flag) for the next chance.
        assertEquals(AyaModeClocks.Companion.Repair.RUN, step(false, true) { true })
        assertEquals(AyaModeClocks.Companion.Repair.WAIT, step(false, true) { false })
        // Done: nothing, ever again.
        assertEquals(AyaModeClocks.Companion.Repair.SKIP, step(true, true) { true })
    }

    @Test fun theRepairCountsOnlyOnceItOutlivesTheOldWatchdog() = kotlinx.coroutines.runBlocking {
        // An in-app update with a cap held: the old version's watchdog drops the entry again just after the repair.
        var listed = false
        var runs = 0
        val run: suspend () -> Boolean = { runs++; listed = true; listed }
        assertTrue(AyaModeClocks.repairSettled(run) { listed = false })
        assertEquals(2, runs)
        assertTrue("put back after the old restart", listed)
        // The repair itself failing: not done, and no second try in this round.
        runs = 0
        assertFalse(AyaModeClocks.repairSettled({ runs++; false }) { })
        assertEquals(1, runs)
        // Listed first, but the second check cannot list it (no shell any more): not done.
        assertFalse(AyaModeClocks.repairSettled({ runs++ == 1 }) { })
    }

    @Test fun capsAreAppliedAgainWhenTheWatchdogHandedTheClocksBack() {
        val balanced = mapOf(0 to 1_500_000, 4 to 1_530_000)
        // Next start after a crash or force-stop: the pref still says Balanced, the clocks are back at the user's mode.
        assertFalse(AyaModeClocks.stillApplied(balanced, balanced, mapOf(0 to 2_000_000, 4 to 2_050_000)))
        // The cap is in force (or lower, from the user's own mode or heat): no Home restart.
        assertTrue(AyaModeClocks.stillApplied(balanced, balanced, mapOf(0 to 1_500_000, 4 to 1_530_000)))
        assertTrue(AyaModeClocks.stillApplied(balanced, balanced, mapOf(0 to 1_200_000, 4 to 1_530_000)))
        // A cpu that could not be read, or other caps: not known to hold.
        assertFalse(AyaModeClocks.stillApplied(balanced, balanced, mapOf(0 to 1_500_000)))
        assertFalse(AyaModeClocks.stillApplied(balanced, mapOf(0 to 1_175_000, 4 to 1_169_000), mapOf(0 to 1_500_000, 4 to 1_530_000)))
    }

    @Test fun capsAreCheckedUntilAnEarlierProcessesWatchdogHasRun() {
        val balanced = mapOf(0 to 1_500_000, 4 to 1_530_000)
        val released = mapOf(0 to 2_000_000, 4 to 2_050_000)
        var clocks = balanced
        var checked = false
        val log = mutableListOf<String>()
        // The new process's cycles (seconds after its start); the old watchdog releases the cap at 2 s.
        for (t in listOf(1, 2, 3, 5, 7, 9, 11)) {
            if (t == 2) clocks = released
            var read = false
            val (again, done) = AyaModeClocks.recheck(checked, balanced, balanced, t * 1000L) { read = true; clocks }
            if (again) clocks = balanced // written again through Home
            if (done) checked = true
            log += "$t:${if (again) "again" else if (read) "held" else "-"}${if (checked) ",checked" else ""}"
        }
        // In force at 1 s, released at 2 s and written again by that cycle, checked from 8 s on, then no reads.
        assertEquals(listOf("1:held", "2:again", "3:held", "5:held", "7:held", "9:held,checked", "11:-,checked"), log)
    }
}
