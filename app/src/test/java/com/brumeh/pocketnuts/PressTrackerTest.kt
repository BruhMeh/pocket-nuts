package com.brumeh.pocketnuts

import android.view.KeyEvent
import com.brumeh.pocketnuts.ui.PressTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PressTrackerTest {
    private val down = KeyEvent.ACTION_DOWN
    private val up = KeyEvent.ACTION_UP
    private val dpadDown = KeyEvent.KEYCODE_DPAD_DOWN
    private val center = KeyEvent.KEYCODE_DPAD_CENTER

    @Test fun theRepeatsOfAPressSpentOnLeavingTouchModeAreSwallowed() {
        val p = PressTracker()
        // Its first down never came: Android used it to leave touch mode.
        assertTrue(p.swallow(dpadDown, down, 1))
        assertTrue(p.swallow(dpadDown, down, 2))
        assertTrue(p.swallow(dpadDown, up, 0))
        // The next press is a normal one, repeats included.
        assertFalse(p.swallow(dpadDown, down, 0))
        assertFalse(p.swallow(dpadDown, down, 1))
        assertFalse(p.swallow(dpadDown, up, 0))
    }

    @Test fun aHeldAAfterATouchDoesNotPress() {
        val p = PressTracker()
        // A reaches the window, but its DPAD_CENTER fallback's first down left touch mode.
        assertFalse(p.swallow(KeyEvent.KEYCODE_BUTTON_A, down, 0))
        assertTrue(p.swallow(center, down, 1))
        assertTrue(p.swallow(center, up, 0))
        assertFalse(p.swallow(KeyEvent.KEYCODE_BUTTON_A, up, 0))
    }

    @Test fun aPressHeldWhileTheStartIsPlacedIsDeadToItsEnd() {
        val p = PressTracker()
        // A reaches the window; its DPAD_CENTER fallback's down is seen, then consumed while the page loads.
        assertFalse(p.swallow(KeyEvent.KEYCODE_BUTTON_A, down, 0))
        assertFalse(p.swallow(center, down, 0))
        p.forget(center)
        // Apply all took focus meanwhile: the repeats and the up that would click it are swallowed.
        assertTrue(p.swallow(center, down, 1))
        assertTrue(p.swallow(center, up, 0))
        assertFalse(p.swallow(KeyEvent.KEYCODE_BUTTON_A, up, 0))
        // The next press is a normal one.
        assertFalse(p.swallow(center, down, 0))
        assertFalse(p.swallow(center, up, 0))
    }
}
