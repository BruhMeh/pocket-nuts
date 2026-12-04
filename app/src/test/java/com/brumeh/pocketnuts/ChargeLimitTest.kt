package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.ChargeBackend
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
        assertEquals("echo 1 > /sys/class/power_supply/ts_charger/online", ChargeLimit.command(ChargeBackend.TS, stop = true, limit = 60))
        assertNull(ChargeLimit.backend(""))
    }

    @Test fun ayaneoReleaseOnlyUndoesOurOwnStop() {
        // The limit set in AyaSettings (status 0) must survive the service stopping.
        val release = ChargeLimit.command(ChargeBackend.AYANEO, stop = false, limit = 80)
        assertTrue(release, release.startsWith("[ \"\$(settings get system ayaneo/share/bypass_power_supply_status)\" = 1 ] && {"))
        assertTrue(ChargeLimit.command(ChargeBackend.AYANEO, stop = true, limit = 80).contains("_status 1"))
    }
}
