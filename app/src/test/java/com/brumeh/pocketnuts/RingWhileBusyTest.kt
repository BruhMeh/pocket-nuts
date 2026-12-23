package com.brumeh.pocketnuts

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
}
