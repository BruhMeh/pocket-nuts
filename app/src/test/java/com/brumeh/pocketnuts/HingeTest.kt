package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AutoAction
import com.brumeh.pocketnuts.tdp.AutoStyle
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.AutomationCommand
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.FanMode
import com.brumeh.pocketnuts.tdp.HingeApi
import com.brumeh.pocketnuts.tdp.HingeWatch
import com.brumeh.pocketnuts.tdp.OverlayMode
import com.brumeh.pocketnuts.tdp.TdpRepository
import com.brumeh.pocketnuts.tdp.TdpRuntime
import com.brumeh.pocketnuts.tdp.TdpService
import com.brumeh.pocketnuts.tdp.TdpSettings
import com.brumeh.pocketnuts.tdp.TelemetrySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class HingeTest {
    @Test fun setTakesEveryAutomationKeyWithoutAToken() {
        val (c, error) = HingeApi.command(
            mapOf("control" to "true", "overlay" to "full", "profile" to "com.game", "fps" to "60", "mode" to "smooth", "fan" to "quiet"),
        )
        assertNull(error)
        assertEquals(AutomationCommand(true, OverlayMode.FULL, "com.game", 60, AutoStyle.CONSERVATIVE, FanMode.QUIET), c)
        assertEquals(AutomationCommand(fps = 0), HingeApi.command(mapOf("fps" to "0")).first)
    }

    @Test fun setRefusesWhatItCannotApply() {
        assertEquals("unknown key: token", HingeApi.command(mapOf("fps" to "60", "token" to "x")).second)
        assertEquals("bad value for fps: 500", HingeApi.command(mapOf("fps" to "500")).second)
        assertEquals("bad value for mode: turbo", HingeApi.command(mapOf("mode" to "turbo")).second)
        assertEquals("bad value for profile: ../x", HingeApi.command(mapOf("profile" to "../x", "fps" to "60")).second)
        assertEquals("nothing to set", HingeApi.command(emptyMap()).second)
        assertNull(HingeApi.command(mapOf("fps" to "500")).first)
    }

    @Test fun callChecksThePermissionBeforeAnything() {
        var applied = 0
        var watched = 0
        var read = 0
        for (method in listOf("set", "watch", "nope")) {
            try {
                HingeApi.call(method, { read++; mapOf("fps" to "60") }, enforce = { throw SecurityException("no") }, apply = { applied++ }, watch = { watched++ })
                fail("$method went through without the permission")
            } catch (_: SecurityException) {
            }
        }
        assertEquals(listOf(0, 0, 0), listOf(applied, watched, read))
        // With it: applied once, a bad command applies nothing.
        val ok = HingeApi.call("set", { mapOf("fps" to "60") }, {}, { applied++ }, { watched++ })
        val bad = HingeApi.call("set", { mapOf("fps" to "7") }, {}, { applied++ }, { watched++ })
        assertEquals(HingeApi.Reply(true), ok)
        assertFalse(bad.ok)
        assertEquals(HingeApi.Reply(true), HingeApi.call("watch", { emptyMap() }, {}, { applied++ }, { watched++ }))
        assertEquals("unknown method: nope", HingeApi.call("nope", { emptyMap() }, {}, { applied++ }, { watched++ }).error)
        assertEquals(listOf(1, 1), listOf(applied, watched))
    }

    @Test fun aProfileAloneIsRefused() {
        assertEquals("profile needs fps, mode or fan", HingeApi.command(mapOf("profile" to "com.game")).second)
        var applied = 0
        assertEquals(HingeApi.Reply(false, "profile needs fps, mode or fan"), HingeApi.call("set", { mapOf("profile" to "com.game") }, {}, { applied++ }, {}))
        assertEquals(0, applied)
        assertNull(HingeApi.command(mapOf("profile" to "com.game", "mode" to "balanced")).second)
    }

    @Test fun anOverlayWithoutDisplayOverAppsIsRefusedAndNothingApplied() {
        var applied = 0
        var asked = 0
        val no = { asked++; false }
        val refused = HingeApi.call("set", { mapOf("overlay" to "mini", "profile" to "com.game", "fps" to "60") }, {}, { applied++ }, {}, no)
        assertEquals(HingeApi.Reply(false, "overlay_not_allowed"), refused)
        assertEquals(0, applied)
        // Off needs no permission, nor does a set without an overlay: the check is not even asked.
        assertEquals(HingeApi.Reply(true), HingeApi.call("set", { mapOf("overlay" to "off") }, {}, { applied++ }, {}, no))
        assertEquals(HingeApi.Reply(true), HingeApi.call("set", { mapOf("fps" to "60") }, {}, { applied++ }, {}, no))
        assertEquals(listOf(2, 1), listOf(applied, asked))
        // With the permission it applies.
        assertEquals(HingeApi.Reply(true), HingeApi.call("set", { mapOf("overlay" to "mini") }, {}, { applied++ }, {}, { true }))
        assertEquals(3, applied)
    }

    @Test fun aFailureIsAnAnswerAndThePermissionStillThrows() {
        val r = HingeApi.call("set", { mapOf("fps" to "60") }, {}, { error("disk full") }, {})
        assertEquals(HingeApi.Reply(false, "failed: IllegalStateException"), r)
        assertFalse(HingeApi.call("set", { throw IllegalArgumentException("bad parcel") }, {}, {}, {}).ok)
        try {
            HingeApi.call("watch", { emptyMap() }, {}, {}, { throw SecurityException("no") })
            fail("SecurityException swallowed")
        } catch (_: SecurityException) {
        }
    }

    @Test fun hingeWatchingReadsTheNumbersWithEverythingOff() {
        assertFalse(TdpRepository.readsTelemetry(TdpSettings(), hingeWatching = false))
        assertTrue(TdpRepository.readsTelemetry(TdpSettings(), hingeWatching = true))
        assertTrue(TdpRepository.readsTelemetry(TdpSettings(overlay = OverlayMode.MINI), false))
        assertTrue(TdpRepository.readsTelemetry(TdpSettings(record = true), false))
        assertTrue(TdpRepository.readsTelemetry(TdpSettings(games = mapOf("g" to ClockCaps(autoFps = 60))), false))
        assertTrue(TdpRepository.readsTelemetry(TdpSettings(default = ClockCaps(fan = FanMode.AUTO)), false))
        assertFalse(TdpRepository.readsTelemetry(TdpSettings(default = ClockCaps(fan = FanMode.QUIET)), false))
    }

    @Test fun clockControlOffWhileHingeWatchesHandsTheClocksBack() {
        // stop() with Hinge watching: the service stays, the clocks and fan are restored at once.
        assertFalse(TdpService.stopsNow(hingeWatching = true))
        assertTrue(TdpService.stopsNow(hingeWatching = false))
    }

    @Test fun theServiceStopsWhenNothingKeepsIt() {
        // From the first loop pass: also after a sticky restart, when the watch was lost with the process.
        assertTrue(TdpService.idle(serviceNeeded = false, hingeWatching = false, moveMode = false))
        assertFalse(TdpService.idle(serviceNeeded = false, hingeWatching = true, moveMode = false))
        assertFalse(TdpService.idle(serviceNeeded = true, hingeWatching = false, moveMode = false))
        assertFalse(TdpService.idle(serviceNeeded = false, hingeWatching = false, moveMode = true))
        // A watch from before a restart is gone: a new process starts unwatched.
        assertFalse(HingeWatch().active(0))
    }

    @Test fun watchLapsesAfter15Seconds() {
        val w = HingeWatch()
        assertFalse(w.active(0))
        w.watch(1_000)
        assertTrue(w.active(15_999))
        assertFalse(w.active(16_000))
        w.watch(10_000)
        assertTrue(w.active(24_999))
    }

    @Test fun liveRowHasTheAgreedColumnsVersionFirst() {
        val r = TdpRuntime(
            foreground = "com.game", activeProfile = "com.game", autoFps = 60, fps = 58.5, autoAction = AutoAction.CUT,
            late = 2, low1 = 51.0, powerLimit = 9, at = 1_000,
            live = TelemetrySample(cpuMhz = mapOf(4 to 2400, 0 to 1800), cpuCapMhz = mapOf(0 to 1800, 4 to 2000), gpuMhz = 600, gpuCapMhz = 700, gpuBusy = 80, cpuTemp = 61f, gpuTemp = 64f, skinTemp = 40f, watts = 7.5f, fanRpm = 3200, hot = true),
        )
        val s = TdpSettings(enabled = true, games = mapOf("com.game" to ClockCaps(autoFps = 60, autoStyle = AutoStyle.AGGRESSIVE, fan = FanMode.COOL, overlay = OverlayMode.MINI)))
        val row = HingeApi.live(r, s, alive = true, now = 2_500, versionCode = 21).toMap()
        assertEquals(
            listOf(
                "api", "nuts_version_code", "ts", "age_ms", "running", "game", "profile", "overlay", "control",
                "auto_on", "fps_target", "mode", "action", "power_limit_w", "fps", "low1", "late",
                "watts", "temp_max", "cpu_temp", "gpu_temp", "skin_temp", "fan_rpm", "fan", "hot",
                "gpu_mhz", "gpu_cap_mhz", "gpu_busy", "cpu_mhz_json", "cpu_cap_mhz_json", "limit",
                "refresh_held_hz",
            ),
            HingeApi.live(r, s, true, 2_500, 21).map { it.first },
        )
        assertEquals(1, row["api"])
        assertEquals(1_500L, row["age_ms"])
        assertEquals("mini", row["overlay"])
        assertEquals("aggressive", row["mode"])
        assertEquals("cut", row["action"])
        assertEquals("cool", row["fan"])
        assertEquals(64f, row["temp_max"])
        assertEquals("{\"0\":1800,\"4\":2400}", row["cpu_mhz_json"])
        assertEquals(1, row["hot"])
        // What the overlay marks: the system's limit wins over a target out of reach.
        assertEquals("", row["limit"])
        fun limit(rt: TdpRuntime) = HingeApi.live(rt, s, true, 2_500, 21).toMap()["limit"]
        assertEquals("reach", limit(r.copy(outOfReach = true)))
        assertEquals("system", limit(r.copy(outOfReach = true, systemLimit = AutoTdp.SystemLimit("/gpu", 500, 900))))
        // Nothing read yet: no time, no readings, the profile's settings still there.
        val empty = HingeApi.live(TdpRuntime(), TdpSettings(), alive = false, now = 2_500, versionCode = 21).toMap()
        assertEquals(listOf(null, null, 0, null, null, "", 0, "balanced"), listOf(empty["ts"], empty["age_ms"], empty["running"], empty["temp_max"], empty["cpu_mhz_json"], empty["profile"], empty["fps_target"], empty["mode"]))
    }

    @Test fun refreshPinIsReadFromWhatWasSaved() {
        // The saved value: the user's own rates and the rate pinned, written before the settings are.
        assertEquals("90|null|60", com.brumeh.pocketnuts.tdp.TdpRepository.refreshSaved("90", "null", 60))
        assertEquals(60, com.brumeh.pocketnuts.tdp.TdpRepository.heldHz("90|null|60"))
        // Saved by an older version: held, rate unknown. Nothing saved: no pin.
        assertEquals(0, com.brumeh.pocketnuts.tdp.TdpRepository.heldHz("90|null"))
        assertNull(com.brumeh.pocketnuts.tdp.TdpRepository.heldHz(null))
        // The /live column, last; absent pin is null.
        fun held(hz: Int?) = HingeApi.live(TdpRuntime(), TdpSettings(), false, 2_500, 21, hz).toMap()["refresh_held_hz"]
        assertEquals(120, held(120))
        assertEquals(0, held(0))
        assertNull(held(null))
        assertEquals("refresh_held_hz", HingeApi.live(TdpRuntime(), TdpSettings(), false, 2_500, 21).last().first)
    }

    @Test fun profilesStartWithTheDefault() {
        val s = TdpSettings(default = ClockCaps(autoFps = 30), games = mapOf("z.game" to ClockCaps(fan = FanMode.AUTO), "a.game" to ClockCaps()))
        val rows = HingeApi.profiles(s) { if (it.isEmpty()) "Default" else it.uppercase() }
        assertEquals(listOf("", "a.game", "z.game"), rows.map { it[0] })
        assertEquals(listOf("", "Default", 30, "balanced", "ayaneo"), rows[0])
        assertEquals("auto", rows[2][4])
    }

    private val release = "76127E81C98308874BBE9ADB4529FEC01DC3339A1FE80E22DD30F475B154180E"
    private val debug = "1E2795E232ACC7032F1E19ADC1621EE73B879B41D143D13E0144BD4436B3EF7D"

    private fun certs(set: String) =
        Regex("<item>([0-9A-F]{64})</item>").findAll(File("src/$set/res/values/hinge_certs.xml").readText()).map { it.groupValues[1] }.toList()

    @Test fun releaseTrustsOnlyHingesReleaseKey() {
        assertEquals(listOf(release), certs("main"))
        assertEquals(listOf(release, debug), certs("debug"))
        // Nothing but main may supply a release build's list.
        assertFalse(File("src/release").exists())
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:protectionLevel=\"signature|knownSigner\""))
        assertTrue(manifest.contains("android:knownCerts=\"@array/hinge_certs\""))
        assertTrue(Regex("""\.tdp\.HingeProvider"[^>]*android:permission="\$\{applicationId\}\.permission\.HINGE"""").containsMatchIn(manifest))
    }
}
