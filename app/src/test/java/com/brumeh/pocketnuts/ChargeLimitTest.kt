package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.shell.NoBackendException
import com.brumeh.pocketnuts.shell.ShellResult
import com.brumeh.pocketnuts.tdp.ChargeBackend
import com.brumeh.pocketnuts.tdp.ChargeController
import com.brumeh.pocketnuts.tdp.ChargeHold
import com.brumeh.pocketnuts.tdp.ChargeIssue
import com.brumeh.pocketnuts.tdp.ChargeLimit
import com.brumeh.pocketnuts.tdp.ChargeSettings
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeLimitTest {
    private val limit = ChargeSettings(enabled = true, limit = 80)

    @Test fun stopsAtTheLimitAndResumesFivePercentUnder() {
        assertFalse(ChargeLimit.shouldStop(79, limit, stopped = false))
        assertTrue(ChargeLimit.shouldStop(80, limit, stopped = false))
        // Once stopped it stays stopped until the battery drops to 75%.
        assertTrue(ChargeLimit.shouldStop(78, limit, stopped = true))
        assertTrue(ChargeLimit.shouldStop(76, limit, stopped = true))
        assertFalse(ChargeLimit.shouldStop(75, limit, stopped = true))
    }

    @Test fun bypassHoldsAtTheLimit() {
        val bypass = limit.copy(bypass = true)
        assertTrue(ChargeLimit.shouldStop(80, bypass, stopped = true))
        assertFalse(ChargeLimit.shouldStop(79, bypass, stopped = true))
    }

    @Test fun offNeverStops() {
        assertFalse(ChargeLimit.shouldStop(100, ChargeSettings(), stopped = true))
    }

    @Test fun picksTheBackendFromWhatExists() {
        assertEquals(ChargeBackend.QCOM, ChargeLimit.backend("qcom\n"))
        assertEquals(ChargeBackend.AYANEO, ChargeLimit.backend("aya\n"))
        // MICRO 2 and S2 Pro have both: AYANEO's setting needs no root.
        assertEquals(ChargeBackend.AYANEO, ChargeLimit.backend("aya\naya\nqcom\n"))
        // Pocket VERT: the battery switch stops fast charging, so it beats the restrict.
        assertEquals(ChargeBackend.ONLINE, ChargeLimit.backend("online\nqcom\n"))
        // Pocket ACE: the ts_charger switch stops PD charging, which the restrict cannot.
        assertEquals(ChargeBackend.TS, ChargeLimit.backend("ts\nqcom\n"))
        assertEquals(ChargeBackend.ONLINE, ChargeLimit.backend("online\nts\nqcom\n"))
        assertNull(ChargeLimit.backend(""))
    }

    @Test fun g3xGen2WritesBothSwitchesWhateverHappensToOne() {
        // ts_charger stops only PD and the restrict only a plain 5 V source: one alone lets the other charge.
        for (stop in listOf(true, false)) {
            val c = ChargeLimit.command(ChargeBackend.TS, stop, limit = 60)
            assertTrue(c, "echo ${if (stop) 1 else 0} > /sys/class/power_supply/ts_charger/online" in c)
            assertTrue(c, ChargeLimit.command(ChargeBackend.QCOM, stop, limit = 60) in c)
        }
    }

    @Test fun theRestrictNeverStopsWithNoCurrentAtAll() {
        // 0 left the ACE without charging after the release, until a reboot.
        for (b in listOf(ChargeBackend.QCOM, ChargeBackend.TS)) {
            val c = ChargeLimit.command(b, stop = true, limit = 80)
            assertTrue(c, "echo ${ChargeLimit.STOP_CURRENT} > /sys/class/qcom-battery/restrict_cur" in c)
            assertTrue(c, "echo 1 > /sys/class/qcom-battery/restrict_chg" in c)
        }
        assertTrue(ChargeLimit.STOP_CURRENT in 1..999_999)
    }

    @Test fun oneSwitchFailingDoesNotKeepTheOtherAndIsReported() {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        val dir = java.nio.file.Files.createTempDirectory("charge").toFile()
        val root = dir.path.replace('\\', '/')
        /** Runs the release against fake nodes, all stopped; a missing folder makes a write fail. Returns exit code and nodes. */
        fun release(ts: Boolean, qcom: Boolean, cur: Boolean = true): Pair<Int, String> {
            dir.listFiles()?.forEach { it.deleteRecursively() }
            if (ts) java.io.File(dir, "ts").apply { mkdir() }.resolve("online").writeText("1")
            if (qcom) java.io.File(dir, "q").apply { mkdir() }.let {
                it.resolve("restrict_chg").writeText("1")
                // A folder in its place: the write fails.
                if (cur) it.resolve("restrict_cur").writeText("0") else it.resolve("restrict_cur").mkdir()
            }
            val script = ChargeLimit.command(ChargeBackend.TS, stop = false, limit = 80)
                .replace("/sys/class/power_supply/ts_charger", "$root/ts").replace("/sys/class/qcom-battery", "$root/q")
            val f = java.io.File.createTempFile("charge", ".sh").apply { writeText(script + "\n") }
            val rc = ProcessBuilder("sh", f.path).redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor()
            f.delete()
            fun node(p: String) = java.io.File(dir, p).takeIf { it.isFile }?.readText()?.trim() ?: "-"
            return rc to "${node("ts/online")} ${node("q/restrict_chg")} ${node("q/restrict_cur")}"
        }
        try {
            assertEquals(0 to "0 0 1000000", release(ts = true, qcom = true))
            // ts_charger fails: the restrict is released all the same, and the failure is not hidden by it.
            assertEquals(1 to "- 0 1000000", release(ts = false, qcom = true))
            assertEquals(1 to "0 0 -", release(ts = true, qcom = true, cur = false))
            // A model without the restrict is not a failure.
            assertEquals(0 to "0 - -", release(ts = true, qcom = false))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun ayaneoStopWritesItsThreeSettingsAndNeedsAyaWindow() {
        val stop = ChargeLimit.command(ChargeBackend.AYANEO, stop = true, limit = 80)
        val release = ChargeLimit.command(ChargeBackend.AYANEO, stop = false, limit = 80)
        // AyaWindow applies both: it is started, and they fail if it cannot be.
        val service = "am startservice -n com.ayaneo.gamewindow/.service.NotificationService >/dev/null 2>&1; sleep 1; pidof com.ayaneo.gamewindow"
        assertTrue(stop, service in stop)
        assertTrue(release, service in release)
        // Written again, the mode has to change or AyaWindow does not see it.
        assertEquals("settings put system ayaneo/share/bypass_power_supply_mode 0; sleep 1; $stop", ChargeLimit.again(ChargeBackend.AYANEO, 80))
    }

    @Test fun ayaneoReleaseLeavesWhatWasSetInAyaSettingsSince() {
        val sh = runCatching { ProcessBuilder("sh", "-c", "true").start().waitFor() == 0 }.getOrDefault(false)
        org.junit.Assume.assumeTrue("needs sh", sh)
        /** Runs the release of a stop at 60 against these values; returns them after it, as battery/mode/status. */
        fun release(battery: Int, mode: Int, status: Int): String {
            val f = java.io.File.createTempFile("charge", ".sh").apply {
                writeText(
                    "battery=$battery; mode=$mode; status=$status; pm() { return 1; }\n" +
                        "settings() { k=\${3##*_}; if [ \$1 = get ]; then eval echo \\\$\$k; else eval \$k=\$4; fi; }\n" +
                        ChargeLimit.command(ChargeBackend.AYANEO, stop = false, limit = 60) + "\necho \$?:\$battery/\$mode/\$status\n",
                )
            }
            val out = ProcessBuilder("sh", f.path).redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
            f.delete()
            return out
        }
        assertEquals("0:100/0/0", release(60, 1, 1))
        // AyaWindow sets status by itself: a stop of ours is released whatever it says.
        assertEquals("0:100/0/0", release(60, 1, 0))
        // Cut short halfway, either way round.
        assertEquals("0:100/0/0", release(100, 1, 1))
        assertEquals("0:100/0/0", release(60, 0, 1))
        // A limit the user set in AyaSettings since, holding (status 1) or not.
        assertEquals("0:50/0/1", release(50, 0, 1))
        assertEquals("0:85/0/0", release(85, 0, 0))
    }
}

/** In doubt, the device charges. Each test drives the controller with a shell that can fail. */
class ChargeControllerTest {
    private val on = ChargeSettings(enabled = true, limit = 80, bypass = true)
    private val ran = mutableListOf<String>()
    private var stopOk = true
    private var releaseOk = true
    private var watchdogOk = true
    private var access = true
    private var detectOk = true
    private var time = 0L
    private var backend = "ts\nqcom"
    /** What the process outside the app would run if the app died. */
    private var guarded: String? = null

    private val kind get() = ChargeLimit.backend(backend)!!
    private fun isRelease(c: String) = c == ChargeLimit.command(kind, stop = false, limit = 80)
    private val stops get() = ran.count { it == "stop" }
    private val releases get() = ran.count { it == "release" }

    /** The limit kept on disk for a stop of ours. */
    private var kept = 0
    private var onStop: suspend () -> Unit = {}

    private fun controller() = ChargeController(
        exec = { p, cmd ->
            if (!access) throw NoBackendException(p)
            when {
                ChargeLimit.DETECT in cmd -> ShellResult(if (detectOk) 0 else 1, if (detectOk) backend else "")
                cmd == "true" -> ShellResult(0, "")
                isRelease(cmd) -> { ran += "release"; ShellResult(if (releaseOk) 0 else 1, "") }
                else -> { ran += "stop"; assertTrue("kept before stopping", kept != 0); onStop(); ShellResult(if (stopOk) 0 else 1, "") }
            }
        },
        guard = { _, cmd -> if (cmd == null) guarded = null else if (watchdogOk) guarded = cmd; cmd == null || watchdogOk },
        supports = { access },
        held = kept,
        save = { kept = it },
        now = { time },
        log = { said += it },
    )
    private val said = mutableListOf<String>()
    private val c by lazy { controller() }

    private fun run(block: suspend (Int) -> Unit) = kotlinx.coroutines.runBlocking {
        block(c.open())
    }

    @Test fun stopsAtTheLimitAndReleasesOnUnplug() = run { me ->
        c.update(me, 80, true, on)
        assertEquals(listOf("stop"), ran)
        assertTrue(guarded != null)
        // Nothing written again while it holds.
        repeat(5) { c.update(me, 80, true, on) }
        assertEquals(1, stops)
        c.update(me, 80, false, on)
        assertEquals(listOf("stop", "release"), ran)
        assertNull(guarded)
    }

    @Test fun aStopThatFailsHalfwayIsReleased() = run { me ->
        stopOk = false
        c.update(me, 80, true, on)
        // One of the switches may have taken: released right away, and said.
        assertEquals(listOf("stop", "release"), ran)
        assertEquals(ChargeIssue.NOT_HELD, c.issue())
        // A few tries, then it charges on instead of going back and forth.
        repeat(10) { c.update(me, 81, true, on) }
        assertEquals(3, stops)
        assertEquals(3, releases)
        // Unplugged: nothing is wrong any more, and the next charge gets its tries.
        c.update(me, 81, false, on)
        assertNull(c.issue())
        stopOk = true
        c.update(me, 81, true, on)
        assertEquals(4, stops)
        assertNull(c.issue())
    }

    @Test fun aReleaseThatFailsIsTriedUntilItWorks() = run { me ->
        c.update(me, 80, true, on)
        releaseOk = false
        repeat(3) { c.update(me, 79, true, on) }
        assertEquals(3, releases)
        // Until then the process outside the app still has it to do.
        assertTrue(guarded != null)
        releaseOk = true
        c.update(me, 79, true, on)
        repeat(3) { c.update(me, 79, true, on) }
        assertEquals(4, releases)
        assertNull(guarded)
    }

    @Test fun aFailedStopWhoseReleaseFailsTooIsNotForgotten() = run { me ->
        stopOk = false
        releaseOk = false
        c.update(me, 80, true, on)
        c.update(me, 80, false, on)
        assertEquals(listOf("stop", "release", "release"), ran)
        releaseOk = true
        c.update(me, 80, false, on)
        c.update(me, 80, false, on)
        assertEquals(3, releases)
    }

    @Test fun withoutAWatchdogChargingIsNotStopped() = run { me ->
        watchdogOk = false
        c.update(me, 80, true, on)
        assertEquals(0, stops)
        assertEquals(ChargeIssue.NOT_HELD, c.issue())
    }

    @Test fun theServiceGoingAwayReleasesWithASecondTry() = run { me ->
        c.update(me, 80, true, on)
        releaseOk = false
        c.release(me)
        assertEquals(2, releases)
        assertTrue(guarded != null)
        // A broadcast still on its way from that service cannot stop charging again.
        releaseOk = true
        c.update(me, 85, true, on)
        assertEquals(1, stops)
        // The next one starts by releasing what was left, also in another process.
        assertEquals(80, kept)
        controller().let { it.update(it.open(), 50, true, on) }
        assertEquals(3, releases)
        assertEquals(0, kept)
    }

    @Test fun aStopThatIsNotOursIsLeftAlone() = run { me ->
        // Charging held by the limit set in AyaSettings, say: nothing kept, so nothing released.
        c.update(me, 50, true, on)
        c.update(me, 50, false, on)
        c.update(me, 50, true, ChargeSettings())
        c.release(me)
        assertEquals(emptyList<String>(), ran)
    }

    @Test fun aHalfwayStopIsStillReleasedAfterTheLastTry() = run { me ->
        stopOk = false
        releaseOk = false
        repeat(3) { c.update(me, 80, true, on) }
        assertEquals(3, stops)
        assertEquals(3, releases)
        // Plugged in all along: no more stops, and the release again, but not at every broadcast.
        repeat(20) { time += 10_000; c.update(me, 80, true, on) }
        assertEquals(3, stops)
        assertEquals(6, releases)
        releaseOk = true
        repeat(20) { time += 10_000; c.update(me, 80, true, on) }
        assertEquals(7, releases)
        assertEquals(0, kept)
        assertNull(guarded)
    }

    @Test fun aStopWrittenAgainThatFailsIsReleased() = run { me ->
        c.update(me, 80, true, on)
        stopOk = false
        releaseOk = false
        c.update(me, 81, true, on)
        releaseOk = true
        repeat(4) { time += 60_000; c.update(me, 81, true, on) }
        assertEquals(0, kept)
        assertEquals("release", ran.last())
    }

    @Test fun movingTheLimitWhileStoppedWritesNothingAndKeepsTheCount() = run { me ->
        c.update(me, 80, true, on)
        for (level in 81..83) c.update(me, level, true, on)
        assertEquals(4, stops)
        for (limit in listOf(75, 70, 65, 60, 65, 70, 75, 80)) c.update(me, 83, true, on.copy(limit = limit))
        assertEquals(4, stops)
        assertEquals(0, releases)
        // Still one hold: two tries left of the five, not five more.
        for (level in 84..95) c.update(me, level, true, on.copy(limit = 70))
        assertEquals(1 + ChargeHold.MAX_REWRITES, stops)
        // Over the level it charges again.
        c.update(me, 80, true, on.copy(limit = 85))
        assertEquals(1, releases)
    }

    @Test fun shutdownDoesNotWaitForAWriteThatHangs() = run { me ->
        val hangs = kotlinx.coroutines.CompletableDeferred<Unit>()
        onStop = { hangs.await() }
        kotlinx.coroutines.coroutineScope {
            val write = launch { c.update(me, 80, true, on) }
            kotlinx.coroutines.yield()
            val queued = launch { c.update(me, 80, true, on) }
            kotlinx.coroutines.yield()
            kotlinx.coroutines.withTimeout(5_000) { c.release(me, shutdown = true) }
            assertEquals(listOf("stop", "release"), ran)
            // The write ends after all: it finds the service gone and is released once more; the queued one gives up.
            hangs.complete(Unit)
            write.join()
            queued.join()
        }
        assertEquals(1, stops)
        assertEquals("release", ran.last())
        assertEquals(0, kept)
    }

    @Test fun anOldServiceDoesNotReleaseForTheNewOne() = run { me ->
        val next = c.open()
        c.update(next, 80, true, on)
        c.release(me)
        assertEquals(listOf("stop"), ran)
    }

    @Test fun aRisingLevelWritesTheStopAgainWithACap() = run { me ->
        for (level in 80..100) repeat(3) { c.update(me, level, true, on) }
        assertEquals(1 + ChargeHold.MAX_REWRITES, stops)
        assertEquals(ChargeIssue.NOT_HELD, c.issue())
    }

    @Test fun theTrickleOfTheRestrictIsNotAStopUndone() = run { me ->
        // Stopped in the middle of 80 %: the first step comes early and costs one write.
        c.update(me, 80, true, on)
        time += 5 * 60_000; c.update(me, 81, true, on)
        assertEquals(2, stops)
        for (level in 82..94) {
            repeat(40) { time += 60_000; c.update(me, level - 1, true, on) }
            c.update(me, level, true, on)
        }
        assertEquals(2, stops)
        assertNull(c.issue())
        // Undone after all: 10 min a step, as a 5 V port charges.
        for (level in 95..97) { time += 10 * 60_000; c.update(me, level, true, on) }
        assertEquals(5, stops)
        assertEquals(ChargeIssue.NOT_HELD, c.issue())
    }

    @Test fun aSwitchThatStopsForGoodHasNoTrickle() {
        backend = "online"
        run { me ->
            c.update(me, 80, true, on)
            for (level in 81..82) { time += 40 * 60_000; c.update(me, level, true, on) }
            assertEquals(3, stops)
            assertEquals(ChargeIssue.NOT_HELD, c.issue())
        }
    }

    /** Stopped at 80 and released at 79. */
    private suspend fun released(me: Int) {
        c.update(me, 80, true, on)
        c.update(me, 79, true, on, idle = true)
        assertEquals(listOf("stop", "release"), ran)
        assertTrue(c.pending)
    }

    @Test fun aReleaseThatDoesNotBringChargingBackIsReported() = run { me ->
        released(me)
        repeat(2) { time += 60_000; c.update(me, 79, true, on, idle = true) }
        assertNull(c.issue())
        time += 60_000; c.update(me, 79, true, on, idle = true)
        assertEquals(ChargeIssue.NOT_RESUMED, c.issue())
        assertFalse(c.pending)
        // No more stops with this charger in, also if it charges after all.
        for (level in 80..85) { time += 60_000; c.update(me, level, true, on, charging = true) }
        assertEquals(1, stops)
        assertEquals(ChargeIssue.NOT_RESUMED, c.issue())
        c.update(me, 85, false, on)
        assertNull(c.issue())
        c.update(me, 85, true, on)
        assertEquals(2, stops)
    }

    @Test fun aReleaseIsCheckedWithTheLimitTurnedOffToo() = run { me ->
        c.update(me, 80, true, on)
        assertTrue(c.pending)
        repeat(4) { c.update(me, 80, true, ChargeSettings(), idle = true); time += 60_000 }
        assertTrue(c.notResumed)
        assertFalse(c.pending)
        // The service ends: the warning stays.
        c.release(me)
        assertTrue(c.notResumed)
    }

    @Test fun aReleaseThatWorksEndsTheCheck() = run { me ->
        released(me)
        // Right after the release the reading is still the stop's.
        time += 10_000; c.update(me, 79, true, on, charging = true)
        assertTrue(c.pending)
        time += 60_000; c.update(me, 79, true, on, charging = true)
        assertFalse(c.pending)
        // Not charging later on is none of our doing.
        repeat(10) { time += 60_000; c.update(me, 79, true, on, idle = true) }
        assertNull(c.issue())
    }

    @Test fun aReleaseCheckGivesUpOrEndsOnUnplugAndWhenNearlyFull() = run { me ->
        released(me)
        // Neither charging nor "not charging": a weak charger under load. No warning, and not for ever.
        repeat(9) { time += 60_000; c.update(me, 79, true, on, idle = it % 3 == 0) }
        assertTrue(c.pending)
        time += 60_000; c.update(me, 79, true, on)
        assertFalse(c.pending)
        assertNull(c.issue())
        for ((level, plugged) in listOf(79 to false, 95 to true)) {
            c.update(me, 80, true, on)
            c.update(me, 79, true, on, idle = true)
            assertTrue(c.pending)
            c.update(me, level, plugged, ChargeSettings(), idle = true)
            assertFalse(c.pending)
        }
    }

    @Test fun aLevelGoingBackAndForthDoesNotWriteForEver() = run { me ->
        val loose = on.copy(bypass = false)
        repeat(50) { c.update(me, 80, true, loose); c.update(me, 79, true, loose) }
        assertEquals(1 + ChargeHold.MAX_REWRITES, stops)
        // 80 is where it stopped: never past it, so nothing to report.
        assertNull(c.issue())
    }

    @Test fun ayaneosStatusIsCheckedWithACapAndReported() {
        backend = "aya"
        run { me ->
            c.update(me, 80, true, on)
            // The status lags a write: not yet.
            time += 30_000; c.update(me, 80, true, on, charging = true)
            assertEquals(1, stops)
            // Going back and forth gets the same few tries as charging all along, not one a minute for ever.
            repeat(20) {
                time += 60_000; c.update(me, 80, true, on, charging = true)
                time += 5_000; c.update(me, 80, true, on, charging = false)
            }
            assertEquals(1 + ChargeHold.MAX_STATUS_REWRITES, stops)
            assertEquals(ChargeIssue.NOT_HELD, c.issue())
            c.update(me, 80, false, on)
            assertNull(c.issue())
        }
    }

    @Test fun onlyAyaneosStatusIsTrusted() = run { me ->
        // The ACE says "Charging" at 0 mA.
        c.update(me, 80, true, on)
        repeat(5) { time += 60_000; c.update(me, 80, true, on, charging = true) }
        assertEquals(1, stops)
        assertNull(c.issue())
    }

    @Test fun noAccessIsNotAFailedLimit() = run { me ->
        access = false
        c.update(me, 80, true, on)
        assertEquals(ChargeIssue.NO_ACCESS, c.issue())
        assertEquals(emptyList<String>(), said)
        access = true
        assertNull(c.issue())
        c.update(me, 80, true, on)
        assertEquals(1, stops)
    }

    @Test fun aFailedDetectionIsNotKeptAndNoSwitchIsItsOwnState() = kotlinx.coroutines.runBlocking {
        detectOk = false
        assertNull(c.backend())
        assertEquals(ChargeIssue.NO_ACCESS, c.issue())
        detectOk = true
        assertEquals(ChargeBackend.TS, c.backend())
        val none = ChargeController({ _, _ -> ShellResult(0, "") }, { _, _ -> true }, { true }, 0, {}, { 0 }, {})
        assertEquals(ChargeIssue.UNSUPPORTED, none.issue())
    }
}
