package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.FineVolume
import com.brumeh.pocketnuts.tdp.FineVolume.Missing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FineVolumeTest {
    // A plain curve: 2 dB per step under index 15 (0 dB).
    private val db: (Int) -> Float = { i -> (i - 15) * 2f }

    @Test fun aPressMovesOneSubStepAndTheSystemOnlyOnWholeSteps() {
        // 4 sub-steps, sitting on system step 5 (pos 20). The wheel goes up 4 times.
        val positions = (1..4).runningFold(20) { p, _ -> FineVolume.move(p, 4, 1, 15) }
        assertEquals(listOf(20, 21, 22, 23, 24), positions)
        assertEquals(listOf(5, 6, 6, 6, 6), positions.map { FineVolume.index(it, 4) })
        // Never past the ends.
        assertEquals(60, FineVolume.move(60, 4, 1, 15))
        assertEquals(0, FineVolume.move(0, 4, -1, 15))
    }

    @Test fun accessibilityListKeepsTheOtherServices() {
        val svc = "com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService"
        assertEquals(svc, FineVolume.services("null", svc, on = true))
        assertEquals("a/.A:$svc", FineVolume.services("a/.A", svc, on = true))
        assertEquals("a/.A:$svc", FineVolume.services("a/.A:$svc", svc, on = true))
        assertEquals("a/.A", FineVolume.services("a/.A:$svc", svc, on = false))
        assertEquals("", FineVolume.services(svc, svc, on = false))
    }

    @Test fun serviceGoesBackOnlyAfterAForceStop() {
        val svc = "com.brumeh.pocketnuts/com.brumeh.pocketnuts.tdp.VolumeKeyService"
        fun missing(steps: Int = 3, connected: Boolean = true, forceStopped: Boolean = true, list: String? = "a/.A") =
            FineVolume.missing(steps, connected, forceStopped, list, svc)
        assertEquals(Missing.PUT_BACK, missing())
        assertEquals(Missing.PUT_BACK, missing(list = null)) // It was the only one.
        assertEquals(Missing.NO, missing(steps = 0)) // Standard.
        assertEquals(Missing.NO, missing(connected = false)) // Off by hand, then force-stopped.
        assertEquals(Missing.BY_HAND, missing(forceStopped = false)) // Off by hand while the crashed app was not running.
        assertEquals(Missing.NO, missing(list = "a/.A:$svc"))
    }

    @Test fun gainFillsTheGapBelowEachStep() {
        assertEquals(0f, FineVolume.gainDb(20, 4, db), 1e-6f) // exactly on step 5
        // Even dB steps: 1/4, 2/4, 3/4 of the way from step 5 to 6 (2 dB apart), system at 6.
        assertEquals(-1.5f, FineVolume.gainDb(21, 4, db), 1e-6f)
        assertEquals(-1.0f, FineVolume.gainDb(22, 4, db), 1e-6f)
        assertEquals(-0.5f, FineVolume.gainDb(23, 4, db), 1e-6f)
        // Under step 1 the 1 to 2 size is used; silence stays silence.
        assertEquals(-1.5f, FineVolume.gainDb(1, 4, db), 1e-6f)
        assertEquals(0f, FineVolume.gainDb(0, 4, db), 1e-6f)
    }
}
