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
        assertEquals(ChargeBackend.QCOM, ChargeLimit.backend("/sys/class/qcom-battery/restrict_chg\n"))
        assertEquals(ChargeBackend.AYANEO, ChargeLimit.backend("/sys/class/seevision/bypass/bypass_enable\n"))
        // Pocket MICRO 2: both; AYANEO's bypass needs no root.
        assertEquals(
            ChargeBackend.AYANEO,
            ChargeLimit.backend("/sys/class/qcom-battery/restrict_chg\n/sys/class/seevision/bypass/bypass_enable\n"),
        )
        assertNull(ChargeLimit.backend(""))
    }
}
