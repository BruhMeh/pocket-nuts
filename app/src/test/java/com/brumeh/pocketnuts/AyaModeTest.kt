package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.AyaMode
import org.junit.Assert.assertEquals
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
}
