package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.ChargeBackend
import com.brumeh.pocketnuts.tdp.ChargeHold
import com.brumeh.pocketnuts.tdp.ChargeLimit
import com.brumeh.pocketnuts.tdp.ChargeSettings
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

    @Test fun g3xGen2WritesBothSwitches() {
        // ts_charger stops only PD and the restrict only a plain 5 V source: one alone lets the other charge.
        val stop = ChargeLimit.command(ChargeBackend.TS, stop = true, limit = 60)
        assertTrue(stop, stop.startsWith("echo 1 > /sys/class/power_supply/ts_charger/online && "))
        assertTrue(stop, ChargeLimit.command(ChargeBackend.QCOM, stop = true, limit = 60) in stop)
        // Released together too, or the device would stay without charging.
        val go = ChargeLimit.command(ChargeBackend.TS, stop = false, limit = 60)
        assertTrue(go, go.startsWith("echo 0 > /sys/class/power_supply/ts_charger/online && "))
        assertTrue(go, ChargeLimit.command(ChargeBackend.QCOM, stop = false, limit = 60) in go)
        // A model without the restrict still succeeds.
        assertTrue(stop, "[ ! -e /sys/class/qcom-battery/restrict_chg ] ||" in stop)
    }

    @Test fun aStopTheFirmwareUndidIsWrittenAgain() {
        var h = ChargeHold(85)
        assertFalse(h.undone(85))
        assertTrue(h.undone(86))
        h = h.copy(rewrites = 1)
        // Once per level, not at every battery broadcast.
        assertFalse(h.undone(86))
        assertFalse(h.failed(86))
        // Still rising after that: the limit is not holding, and the stop goes on being written.
        assertTrue(h.failed(87))
        assertTrue(h.undone(87))
    }

    @Test fun rewritesAreCapped() {
        var h = ChargeHold(80)
        var writes = 0
        for (level in 80..100) repeat(10) { if (h.undone(level)) { writes++; h = h.copy(rewrites = h.rewrites + 1) } }
        assertEquals(ChargeHold.MAX_REWRITES, writes)
    }

    @Test fun aStopUndoneAfterTheBatteryDrainedIsSeenBelowTheLimit() {
        // Held from 85, drained to 79 in use, then charging again: seen at 80, and not a failed limit yet.
        val h = ChargeHold(85, rewrites = 2).at(79)
        assertFalse(h.undone(79))
        assertTrue(h.undone(80))
        assertFalse(h.failed(86))
    }

    @Test fun ayaneosSettingIsWrittenWithItsServiceRunning() {
        val service = "pidof com.ayaneo.gamewindow >/dev/null || am startservice -n com.ayaneo.gamewindow/.service.NotificationService"
        // A stop without the service is ignored, and a release without it leaves the device not charging.
        assertTrue(service in ChargeLimit.command(ChargeBackend.AYANEO, stop = true, limit = 80))
        assertTrue(service in ChargeLimit.command(ChargeBackend.AYANEO, stop = false, limit = 80))
        // Written again, the mode has to change or AyaWindow does not see it.
        val again = ChargeLimit.again(ChargeBackend.AYANEO, 80)
        assertTrue(again, again.startsWith("settings put system ayaneo/share/bypass_power_supply_mode 0; sleep 1; "))
        assertTrue(again, again.endsWith(ChargeLimit.command(ChargeBackend.AYANEO, stop = true, limit = 80)))
        assertEquals(ChargeLimit.command(ChargeBackend.TS, stop = true, limit = 80), ChargeLimit.again(ChargeBackend.TS, 80))
    }

    @Test fun aStatusStillChargingIsWrittenAgainAFewTimes() {
        var h = ChargeHold(85)
        // The status takes a while to follow a write.
        assertFalse(h.stillCharging(charging = true, sinceMs = 30_000))
        assertFalse(h.stillCharging(charging = false, sinceMs = 60_000))
        assertTrue(h.stillCharging(charging = true, sinceMs = 60_000))
        h = h.copy(statusRewrites = ChargeHold.MAX_STATUS_REWRITES)
        assertFalse(h.stillCharging(charging = true, sinceMs = 60_000))
        // A model whose status never changes still has the level to go by.
        assertTrue(h.undone(86))
    }

    @Test fun ayaneoReleaseOnlyUndoesOurOwnStop() {
        // The limit set in AyaSettings (status 0) must survive the service stopping.
        val release = ChargeLimit.command(ChargeBackend.AYANEO, stop = false, limit = 80)
        assertTrue(release, release.startsWith("[ \"\$(settings get system ayaneo/share/bypass_power_supply_status)\" = 1 ] && {"))
        assertTrue(ChargeLimit.command(ChargeBackend.AYANEO, stop = true, limit = 80).contains("_status 1"))
    }
}
