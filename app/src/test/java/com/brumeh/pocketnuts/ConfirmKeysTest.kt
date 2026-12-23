package com.brumeh.pocketnuts

import androidx.compose.ui.focus.FocusDirection
import com.brumeh.pocketnuts.ui.confirmKeyUsed
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmKeysTest {
    @Test fun leftAndRightNeverLeaveAnOpenConfirm() {
        // Stacked buttons: nothing to the right of Cancel; the key is used, so the page cannot move focus out.
        assertTrue(confirmKeyUsed(FocusDirection.Right, moved = false))
        assertTrue(confirmKeyUsed(FocusDirection.Left, moved = false))
        assertTrue(confirmKeyUsed(FocusDirection.Right, moved = true))
    }

    @Test fun upAndDownMoveBetweenItsButtonsElseThePageScrollsALongConfirm() {
        assertTrue(confirmKeyUsed(FocusDirection.Down, moved = true))
        assertFalse(confirmKeyUsed(FocusDirection.Down, moved = false))
        assertFalse(confirmKeyUsed(FocusDirection.Up, moved = false))
    }
}
