package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.busyEnabled
import com.brumeh.pocketnuts.ui.ringOwed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RingWhileBusyTest {
    @Test
    fun aButtonBackFromItsChoicesIsOwedTheRingBusyOrNot() {
        // Cancel or Save: back enabled. Share: back already disabled while the report is made.
        assertTrue(ringOwed(owed = true, busy = false, wasBusy = false, focused = false))
        assertTrue(ringOwed(owed = true, busy = true, wasBusy = false, focused = false))
    }

    @Test
    fun aButtonFocusedAsItsWorkBeginsKeepsTheRing() {
        assertTrue(ringOwed(owed = false, busy = true, wasBusy = false, focused = true))
        // Held to the end: placed back on the enabled button.
        assertTrue(ringOwed(owed = true, busy = false, wasBusy = true, focused = true))
    }

    @Test
    fun aButtonTheRingLeftIsNotOwedIt() {
        // Another control's work (Send report while Report a bug sits unfocused).
        assertFalse(ringOwed(owed = false, busy = true, wasBusy = false, focused = false))
        // The user moved on while it was busy: the ring is not pulled back when it ends.
        assertFalse(ringOwed(owed = true, busy = false, wasBusy = true, focused = false))
        // Idle and unfocused.
        assertFalse(ringOwed(owed = false, busy = false, wasBusy = false, focused = true))
    }

    @Test
    fun aButtonOwedTheRingIsDisabledOnlyOnceItsHolderHasIt() {
        // The work begins: still enabled (its focus stays) until the holder took the ring.
        assertTrue(busyEnabled(busy = true, owedHere = true, held = false))
        assertFalse(busyEnabled(busy = true, owedHere = true, held = true))
        // Not owed the ring: disabled at once.
        assertFalse(busyEnabled(busy = true, owedHere = false, held = false))
        // The work ended: enabled while the holder still has the ring, so it can take it back.
        assertTrue(busyEnabled(busy = false, owedHere = true, held = true))
    }
}
