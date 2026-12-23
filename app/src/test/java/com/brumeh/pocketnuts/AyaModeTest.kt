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

    /** What a restart or put-back left: the list, accessibility_enabled, list writes, and whether Home's service is marked crashed. */
    private data class A11y(val list: String, val en: String, val puts: Int, val crashed: Boolean = false)

    /**
     * Android's accessibility settings as stubs on files. `dumpsys accessibility` prints the lines Android 11
     * and 12 have (Enabled/Binding/Crashed services) unless [dump] is false. [crash]: "bound" = Home killed
     * while listed is marked crashed a moment later (Android 11); "comeback" = marked crashed when it is
     * added again, once. Taking it out of the list clears the mark. Android's removal of Home's entries comes
     * [delay] after the force-stop; [meanwhile] stands for another app turning on then; [kill] stops the
     * script with SIGTERM right after the force-stop.
     */
    private fun a11y(
        script: String, before: String, enabled: String = "1", delay: String = "0.5", removes: Boolean = true,
        meanwhile: String? = null, dump: Boolean = true, crash: String = "bound", kill: Boolean = false, crashed: Boolean = false,
    ): A11y {
        org.junit.Assume.assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("a11y").toFile()
        val d = dir.path.replace('\\', '/')
        java.io.File(dir, "list").writeText(before)
        java.io.File(dir, "en").writeText(enabled)
        if (crashed) java.io.File(dir, "crashed").writeText("")
        val stub = """
            settings() {
              case "${'$'}1 ${'$'}3" in
                "get enabled_accessibility_services") cat $d/list ;;
                "get accessibility_enabled") cat $d/en ;;
                "put enabled_accessibility_services") echo "${'$'}4" > $d/list; echo put >> $d/puts
                  case ":${'$'}4:" in
                    *":$button:"*) [ $crash = comeback ] && [ ! -f $d/once ] && { : > $d/crashed; : > $d/once; } ;;
                    *) rm -f $d/crashed; [ -z "${'$'}4" ] && echo 0 > $d/en ;;
                  esac ;;
                "put accessibility_enabled") echo "${'$'}4" > $d/en ;;
              esac
            }
            dumpsys() {
              case "${'$'}1" in
                package) echo '  com.ayaneo.gamewindow.service.WindowKeyEventService' ;;
                accessibility) ${if (dump) "" else "return 0"}
                  o=; for y in ${'$'}(tr ':' ' ' < $d/list); do [ "${'$'}y" = null ] || o="${'$'}{o:+${'$'}o, }{${'$'}y}"; done
                  echo 'User state['
                  echo '     Bound services:{Service[label=Home, feedbackType[FEEDBACK_GENERIC]]}'
                  echo "     Enabled services:{${'$'}o}"
                  echo '     Binding services:{}'
                  if [ -f $d/crashed ]; then echo '     Crashed services:{{$button}}'; else echo '     Crashed services:{}'; fi ;;
              esac
            }
            am() {
              if [ "${'$'}1" = force-stop ]; then
                case ":${'$'}(cat $d/list):" in *":$button:"*) [ $crash = bound ] && ( sleep 0.3; : > $d/crashed ) & ;; esac
                ${if (removes) "( sleep $delay; k=; for y in \$(tr ':' ' ' < $d/list); do case \"\$y\" in com.ayaneo.home/*|null) ;; *) k=\"\${k:+\$k:}\$y\" ;; esac; done; ${meanwhile?.let { "k=\"\${k:+\$k:}$it\";" } ?: ""} echo \"\${k:-null}\" > $d/list; [ -z \"\$k\" ] && echo 0 > $d/en ) &" else ":"}
                ${if (kill) "sh -c 'kill -TERM \$PPID'" else ":"}
              fi
              # With [kill], a start after the signal counts as a write: the script should have stopped.
              ${if (kill) "[ \"\$1\" = startservice ] && echo start >> $d/puts" else ":"}
              true
            }
        """.trimIndent()
        val f = java.io.File.createTempFile("a11y", ".sh").apply { writeText("$stub\n$script\nwait\n") }
        ProcessBuilder("sh", f.path).redirectErrorStream(true).start().waitFor()
        f.delete()
        val out = A11y(
            java.io.File(dir, "list").readText().trim().ifEmpty { "null" }, java.io.File(dir, "en").readText().trim(),
            java.io.File(dir, "puts").takeIf { it.exists() }?.readLines()?.size ?: 0, java.io.File(dir, "crashed").exists(),
        )
        dir.deleteRecursively()
        return out
    }

    private fun restart(before: String, enabled: String = "1", delay: String = "0.5", removes: Boolean = true, meanwhile: String? = null, dump: Boolean = true, crash: String = "bound", kill: Boolean = false) =
        a11y(AyaModeClocks.RESTART_HOME, before, enabled, delay, removes, meanwhile, dump, crash, kill)

    private val button = "com.ayaneo.home/com.ayaneo.gamewindow.service.WindowKeyEventService"
    private val ours = "com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService"

    @Test fun restartingHomeGivesItsAccessibilityServiceBack() {
        // KPA: AYANEO's button service and our own; ours stays, AYANEO's taken out, then back (two writes).
        assertEquals(A11y("$ours:$button", "1", 2), restart("$button:$ours"))
        // PAM: AYANEO's alone; Android also turned accessibility off with the empty list.
        assertEquals(A11y(button, "1", 2), restart(button))
        // Off before (the user's choice, or already lost): nothing is written.
        assertEquals(A11y("null", "0", 0), restart("null", enabled = "0"))
        assertEquals(A11y(ours, "1", 0), restart(ours))
        // Another app turned on while Home restarted: kept, AYANEO's added once.
        assertEquals(A11y("$ours:org.example.reader/.Service:$button", "1", 2), restart("$button:$ours", meanwhile = "org.example.reader/.Service"))
        // Android never removed it: no duplicate.
        assertEquals(A11y("$ours:$button", "1", 2), restart("$button:$ours", removes = false))
    }

    @Test fun homesServiceIsUnboundBeforeTheRestartSoItIsNotLeftCrashed() {
        // Android 11 marks a service crashed when Home dies with it bound: out of the list first, it never is.
        assertEquals(A11y(button, "1", 2, crashed = false), restart(button, crash = "bound"))
        // Marked crashed anyway when it comes back: seen in the dump, taken out and added once more.
        assertEquals(A11y("$ours:$button", "1", 4, crashed = false), restart("$button:$ours", crash = "comeback"))
        // Dump not readable: listed is enough, as before.
        assertEquals(A11y("$ours:$button", "1", 2, crashed = true), restart("$button:$ours", crash = "comeback", dump = false))
        // Stopped by a signal between taking it out and adding it back: put back on the way out (Home not started after it).
        assertEquals(A11y("$ours:$button", "1", 2), restart("$button:$ours", kill = true, removes = false))
    }

    @Test fun restartingHomeIsTheSameScriptForCapsAndTheWatchdog() {
        val s = AyaModeClocks.RESTART_HOME
        assertTrue(s.indexOf("settings get secure enabled_accessibility_services") < s.indexOf("am force-stop com.ayaneo.home"))
        assertTrue("am startservice -n com.ayaneo.home/com.ayaneo.gamewindow.service.NotificationService" in s)
        assertTrue(s.trimEnd().endsWith("true"))
    }

    @Test fun theButtonLostToOlderVersionsComesBackOnce() {
        val r = AyaModeClocks.REPAIR_BUTTON
        // Lost: added back after the other entries, accessibility on.
        assertEquals(A11y("$ours:$button", "1", 1), a11y(r, ours, enabled = "0"))
        assertEquals(A11y(button, "1", 1), a11y(r, "null", enabled = "0"))
        // Already there and bound: nothing written.
        assertEquals(A11y("$button:$ours", "0", 0), a11y(r, "$button:$ours", enabled = "0"))
        // Listed but crashed (PAM after a restart by an earlier build): taken out and added again.
        assertEquals(A11y("$ours:$button", "1", 2, crashed = false), a11y(r, "$button:$ours", enabled = "1", crashed = true))
        assertEquals(button, AyaModeClocks.BUTTON)
    }

    @Test fun theRepairLeavesFirmwareWithoutTheServiceAlone() {
        org.junit.Assume.assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val f = java.io.File.createTempFile("repair", ".sh").apply { writeText("dumpsys() { echo '  something else'; }\nsettings() { echo put >&2; }\n${AyaModeClocks.REPAIR_BUTTON}\necho rc=$?\n") }
        val out = ProcessBuilder("sh", f.path).start().inputStream.bufferedReader().readText()
        f.delete()
        assertEquals("repaired=absent\nrc=0", out.trim())
    }

    @Test fun aRestartCutShortIsFinishedAtTheNextStart() {
        // Noted before the restart: Home's entries only, and only names safe to quote.
        assertEquals(listOf(button), AyaModeClocks.homeEntries("$ours:$button"))
        assertEquals(emptyList<String>(), AyaModeClocks.homeEntries("null"))
        assertEquals(emptyList<String>(), AyaModeClocks.homeEntries("com.ayaneo.home/x';reboot;'"))
        // Killed after taking them out: the next start puts back what was noted, and the note goes once listed.
        val back = a11y(AyaModeClocks.putBack(listOf(button)), ours, enabled = "0")
        assertEquals(A11y("$ours:$button", "1", 1), back)
        assertTrue(AyaModeClocks.repaired("repaired_list=$ours:$button\nrepaired_enabled=1", listOf(button)))
        assertFalse(AyaModeClocks.repaired("repaired_list=$ours\nrepaired_enabled=1", listOf(button)))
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

    // Killed in the middle of a change: the user's file back.

    private val economy = mapOf(0 to 1_175_000, 6 to 1_169_000)

    @Test fun anUndoNoteSurvivesItsStoredForm() {
        val n = com.brumeh.pocketnuts.tdp.Undo("4", economy, mapOf(0 to 2_000_000, 6 to 2_050_000), economy)
        assertEquals(n, com.brumeh.pocketnuts.tdp.Undo.decode(n.encode()))
        assertNull(com.brumeh.pocketnuts.tdp.Undo.decode(null))
        assertNull(com.brumeh.pocketnuts.tdp.Undo.decode("garbage"))
    }

    @Test fun theNextStartPutsTheUsersValuesBackWhereOursAreLeft() {
        val e = AyaMode.withCaps(file, economy)!!
        val step = AyaModeClocks.Companion::undoStep
        // Killed after the write: ours are in the file; the user's go back, then nothing is left.
        val back = step(e.text, e).back!!
        assertEquals(file, back)
        assertTrue(step(back, e) === com.brumeh.pocketnuts.tdp.Undo.Step.CLEAN)
        // The write back failed: the file still holds ours, so the note stays and it is tried again.
        assertEquals(file, step(e.text, e).back)
        // The user changed a value meanwhile: kept, only ours go back.
        val userCpu6 = e.text.replace("""{"cpuId":6,"selectedFrequency":1169000}""", """{"cpuId":6,"selectedFrequency":1400000}""")
        assertTrue(step(userCpu6, e).back!!.contains("""{"cpuId":6,"selectedFrequency":1400000}"""))
        assertTrue(step(userCpu6, e).back!!.contains("""{"cpuId":0,"selectedFrequency":2000000}"""))
        // The user switched to another mode meanwhile: the noted mode is still fixed, the other left alone.
        val otherMode = e.text.replace(""""currentMode":1""", """"currentMode":0""")
        assertEquals(file.replace(""""currentMode":1""", """"currentMode":0"""), step(otherMode, e).back)
        // No access yet, or a file that does not parse: kept, never written.
        assertTrue(step(null, e) === com.brumeh.pocketnuts.tdp.Undo.Step.KEEP)
        assertTrue(step("{not json", e) === com.brumeh.pocketnuts.tdp.Undo.Step.KEEP)
        // The mode is gone from the file: nothing of ours can be left.
        assertTrue(step(file.replace(""""1":{""", """"9":{"""), e) === com.brumeh.pocketnuts.tdp.Undo.Step.CLEAN)
    }

    @Test fun homeIsStartedAgainOnlyWhereItAppliedOurValues() {
        val e = AyaMode.withCaps(file, mapOf(0 to 1_175_000, 6 to 3_000_000))!!
        assertTrue(AyaModeClocks.homeHolds(e, mapOf(0 to 1_175_000, 6 to 2_050_000)))
        assertFalse(AyaModeClocks.homeHolds(e, mapOf(0 to 2_000_000, 6 to 2_050_000)))
        // A cpu the cap did not lower says nothing; one that cannot be read may hold ours: Home is restarted once.
        assertTrue(AyaModeClocks.homeHolds(e, mapOf(6 to 2_050_000)))
        assertTrue(AyaModeClocks.homeHolds(e, emptyMap()))
    }

    /**
     * The file side on the device: [steps] run in order on a mode file holding the user's [file], with the
     * note in its own folder (`U`); returns the file's text after them.
     */
    private fun onDevice(vararg steps: String, userEdit: Boolean = false, noted: Boolean = true): String {
        org.junit.Assume.assumeTrue("needs sh", runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))
        val dir = java.nio.file.Files.createTempDirectory("aya").toFile()
        val d = dir.path.replace('\\', '/')
        val mode = java.io.File(dir, "mode.config").apply { writeText(file) }
        val e = AyaMode.withCaps(file, economy)!!
        val write = if (noted) AyaModeClocks.noteAndWrite("$d/mode.config", e.text) else ":"
        val user = if (userEdit) "sed -i 's/1169000/1400000/' $d/mode.config" else ":"
        val body = listOf("export U=$d/note M=$d/mode.config", write, user, *steps).joinToString("\n")
        a11yScript(body)
        val out = mode.readText()
        held = java.io.File(dir, "mode.config.hold").takeIf { it.exists() }?.readText()
        dir.deleteRecursively()
        return out
    }

    /** The mode file as the fixed wait of [AyaModeClocks.capsRestart] began, when a step records it. */
    private var held: String? = null
    private val recordHold = "sleep() { [ \"${'$'}1\" = 0.3 ] && cp \"${'$'}M\" \"${'$'}M.hold\"; command sleep \"${'$'}1\"; }"

    private fun a11yScript(body: String) = a11y(body, "$button:$ours", removes = false)

    private val killed = ""
    private val watchdog get() = AyaModeClocks.RELEASE
    private val survivor get() = AyaModeClocks.capsRestart("true", "0.3")

    @Test fun killedAfterTheWriteTheRestartsPutTheFileBack() {
        val e = AyaMode.withCaps(file, economy)!!
        // Nothing ran after the write: the file holds ours (what the next start's note then fixes).
        assertEquals(e.text, onDevice(killed))
        // The watchdog's release, seconds after the kill: the file back byte for byte before Home starts.
        assertEquals(file, onDevice(watchdog))
        // The restart already running finishes on its own.
        assertEquals(file, onDevice(survivor))
        // Both, in either order, and at once.
        assertEquals(file, onDevice(survivor, watchdog))
        assertEquals(file, onDevice(watchdog, survivor))
        assertEquals(file, onDevice("( $survivor ) & ( $watchdog ) & wait"))
        // The user changed the file meanwhile: not ours any more, left alone (the note's values fix it later).
        assertEquals(e.text.replace("1169000", "1400000"), onDevice(watchdog, userEdit = true))
    }

    @Test fun aFileLeftEmptyByAKillIsMendedOnlyWithANote() {
        // Killed while the put-back had the file open for writing: empty, never parses; the copy goes back.
        assertEquals(file, onDevice(": > ${'$'}M", watchdog))
        // No note: an empty file is not ours to touch.
        assertEquals("", onDevice(": > ${'$'}M", watchdog, noted = false))
    }

    @Test fun aRestartWithANotePendingPutsTheNotedEntriesBack() {
        // An earlier restart emptied the list and was killed: this one finds nothing of Home's listed, but the
        // note's entries go back, accessibility on.
        assertEquals(A11y(button, "1", 2), a11y("NOTED='$button'\n${AyaModeClocks.RESTART_HOME}", "null", enabled = "0", removes = false))
        assertEquals(A11y("$ours:$button", "1", 2), a11y("NOTED='$button'\n${AyaModeClocks.RESTART_HOME}", ours, removes = false))
        // No note: as before, nothing turned on.
        assertEquals(A11y("null", "0", 0), a11y("NOTED=''\n${AyaModeClocks.RESTART_HOME}", "null", enabled = "0", removes = false))
    }

    @Test fun aResumedRestartIsDoneOnlyOnceTheEntryOutlivesAndroidsRemoval() = kotlinx.coroutines.runBlocking {
        // Put back, then Android's removal for the killed restart's force-stop drops it: the second look adds it again.
        var listed = false
        var looks = 0
        assertTrue(AyaModeClocks.repairSettled({ looks++; listed = true; listed }) { listed = false })
        assertEquals(2, looks)
        // Gone at the second look and not listable then: the note stays for the next start.
        assertFalse(AyaModeClocks.repairSettled({ looks++ == 2 }) { })
    }

    @Test fun clocksAlreadyAtOurValuesKeepOurFileAFixedTime() {
        val e = AyaMode.withCaps(file, economy)!!
        // The caps before were the same: the clocks pass before Home restarts, so our file stays through the
        // fixed wait after Home started, then the user's comes back.
        assertEquals(file, onDevice(recordHold, survivor))
        assertEquals(e.text, held)
        // The clocks change only once Home read the file: no fixed wait, the file back as soon as they show it.
        val clocksFollowHome = "am() { [ \"${'$'}1\" = startservice ] && : > \"${'$'}M.clock\"; true; }"
        assertEquals(file, onDevice(recordHold, clocksFollowHome, AyaModeClocks.capsRestart("[ -f \"${'$'}M.clock\" ]", "0.3")))
        assertNull(held)
        // Home's start to the cap in the clocks: up to 5.4 s measured, so both waits allow 8 s.
        val real = AyaModeClocks.capsRestart("true")
        assertTrue("sleep 8;" in real)
        assertTrue("seq 1 40); do" in real && "sleep 0.2" in real)
    }

    @Test fun aCapLostAfterARestartIsSeenAndWrittenAgainOnce() = kotlinx.coroutines.runBlocking {
        val c = AyaModeClocks.Companion.CapCheck(0)
        val cap = economy
        val stock = mapOf(0 to 2_000_000, 6 to 2_050_000)
        var reads = 0
        suspend fun force(t: Long, clocks: Map<Int, Int>) = c.force(cap, cap, t * 1000) { reads++; clocks }
        // Applied, the clocks showed the cap before the restart; Home then applied the user's values.
        c.restarted(2_000)
        assertFalse(force(3, cap))
        assertTrue("lost after the restart: written again", force(5, stock))
        // Nothing written (AYANEO Home in front, or the write failed): asked again, and again.
        c.done(false, 5_000)
        assertTrue(force(5, stock))
        c.done(false, 5_000)
        assertTrue(force(6, stock))
        // Written this time.
        c.restarted(6_000)
        c.done(true, 6_000)
        // Still not taking: no second forced write, the window still open.
        assertFalse(force(7, stock))
        c.done(true, 7_000)
        assertFalse(force(13, stock))
        c.done(true, 14_000)
        // Past SETTLE_MS after the last restart: done, nothing read any more.
        val before = reads
        assertFalse(force(15, stock))
        assertEquals(before, reads)
        // A later change of caps starts a new window, with its own retry.
        val balanced = mapOf(0 to 1_500_000, 6 to 1_530_000)
        assertFalse(c.force(balanced, cap, 20_000) { stock })
        c.restarted(21_000)
        c.done(true, 21_000)
        assertTrue(c.force(balanced, balanced, 30_000 - 2_000) { stock })
    }

    /**
     * Cycles of [AyaModeClocks.apply] where the clocks cannot be read (KPA: scaling_max_freq 0660 system):
     * each pair is (second, caps wanted); returns how many times the file was written.
     */
    private fun writesWithUnreadClocks(startApplied: Map<Int, Int>, vararg cycles: Pair<Int, Map<Int, Int>>): Int = kotlinx.coroutines.runBlocking {
        val c = AyaModeClocks.Companion.CapCheck(0)
        var applied = startApplied
        var writes = 0
        for ((s, caps) in cycles) {
            val t = s * 1000L
            val force = c.force(caps, applied, t) { emptyMap() }
            if (caps != applied || force) {
                writes++
                applied = caps
                c.wrote(caps)
                c.restarted(t)
            }
            c.done(true, t)
        }
        writes
    }

    @Test fun clocksThatCannotBeReadDoNotForceASecondWrite() {
        val balanced = mapOf(0 to 1_500_000, 6 to 1_530_000)
        val later = (1..20).map { it * 2 to economy }.toTypedArray()
        // Process start, caps known only from the pref: one write (a watchdog may have released them), then none.
        assertEquals(1, writesWithUnreadClocks(economy, 1 to economy, *later))
        // A change made here: one write, none in the cycles after, past SETTLE_MS too.
        assertEquals(1, writesWithUnreadClocks(emptyMap(), 1 to economy, *later))
        // Two changes: two writes.
        assertEquals(2, writesWithUnreadClocks(emptyMap(), 1 to economy, 3 to economy, 5 to balanced, 7 to balanced, 30 to balanced))
        // A readable cpu above its cap is still lost, also for caps written here.
        val stock = mapOf(0 to 2_000_000, 6 to 2_050_000)
        assertFalse(AyaModeClocks.recheck(false, economy, economy, 0, trustUnread = true) { mapOf(0 to 1_175_000) }.first)
        assertTrue(AyaModeClocks.recheck(false, economy, economy, 0, trustUnread = true) { stock }.first)
        assertTrue(AyaModeClocks.recheck(false, economy, economy, 0) { emptyMap() }.first)
    }

    @Test fun clocksThatCannotBeReadKeepOurFileForTheHoldWithoutTheWait() {
        val e = AyaMode.withCaps(file, economy)!!
        // The check never passes (nothing to read): the fixed hold, not the 40 rounds.
        assertEquals(file, onDevice(recordHold, AyaModeClocks.capsRestart("false", "0.3", readable = "false")))
        assertEquals(e.text, held)
        assertTrue("[ -n" in AyaMode.clocksReadable(economy))
    }
}
