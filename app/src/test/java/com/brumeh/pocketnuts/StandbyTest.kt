package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.StandbyStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StandbyTest {
    @Test fun parsesCheckinFromThePocketAirMini() {
        val s = StandbyStats.parse(
            """
            9,0,l,bt,2,864845301,123411941,875833762,134400402,1786324656795,864545115,123111757,4603,4604000,4604000,0
            9,0,l,dc,89,90,3,87,4143,4005,0,0,92,3913
            """.trimIndent(),
        )!!
        assertEquals(240.15, s.offHours, 0.01)
        assertEquals(85, s.deepSleepPct)
        assertEquals(87, s.drainPct)
        assertEquals(4005, s.drainMah)
        assertEquals(16, s.avgMa)
        assertEquals(11.5, s.standbyDays!!, 0.1)
    }

    @Test fun twoCellPackCountsBoxMah() {
        // Same stats as the Air Mini, read on a 2-cell pack (8.86 V full): mAh double, % unchanged.
        val s = StandbyStats.parse(
            """
            9,0,l,bt,2,864845301,123411941,875833762,134400402,1786324656795,864545115,123111757,4603,4604000,4604000,0
            9,0,l,dc,89,90,3,87,4143,4005,0,0,92,3913
            vmax=8859000
            """.trimIndent(),
        )!!
        assertEquals(8010, s.drainMah)
        assertEquals(9206, s.capacityMah)
        assertEquals(87, s.drainPct)
    }

    @Test fun needsAnHourOffAndAVisibleDrop() {
        // Konkr Pocket Advance left on USB: 19 h counted as screen off, but no drop.
        val s = StandbyStats.parse("9,0,l,bt,0,69272923,628661,70078612,1434350,1795918318062,69216707,572445,4022,4022000,4022000,0\n9,0,l,dc,0,0,0,0,0,0,0,0,0,0")!!
        assertNull(s.standbyDays)
        assertNull(s.avgMa)
        assertNull(StandbyStats.parse("9,0,l,bt,0,1,1,1,1,1,1800000,1000,4022,0,0,0\n9,0,l,dc,0,0,0,0,0,0,0,0,0,0"))
        assertNull(StandbyStats.parse("garbage"))
    }
}
