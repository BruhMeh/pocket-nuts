package com.brumeh.pocketnuts

import android.view.KeyEvent
import com.brumeh.pocketnuts.ui.PressTracker
import com.brumeh.pocketnuts.ui.movesOrClicks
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

    @Test fun keysThatMoveOrClickAreHeldWhilePlacingOthersStayFree() {
        listOf(
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_TAB,
        ).forEach { assertTrue("$it", movesOrClicks(it)) }
        listOf(
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_X,
        ).forEach { assertFalse("$it", movesOrClicks(it)) }
    }

    @Test fun aHeldABeforeItsFallbackIsDeadToItsEndAndMakesNoFallback() {
        val p = PressTracker()
        // A's first down while the start is placed: held at once (consumed, so Android makes no DPAD_CENTER).
        assertFalse(p.swallow(KeyEvent.KEYCODE_BUTTON_A, down, 0))
        assertTrue(movesOrClicks(KeyEvent.KEYCODE_BUTTON_A))
        p.forget(KeyEvent.KEYCODE_BUTTON_A)
        // Still held after the placing ended (past the 5 s): its repeats and its up never reach a control.
        assertTrue(p.swallow(KeyEvent.KEYCODE_BUTTON_A, down, 40))
        assertTrue(p.swallow(KeyEvent.KEYCODE_BUTTON_A, up, 0))
        // A press begun before the placing, whose repeat arrives during it: forgotten from then on.
        assertFalse(p.swallow(KeyEvent.KEYCODE_BUTTON_A, down, 0))
        assertFalse(p.swallow(KeyEvent.KEYCODE_BUTTON_A, down, 1))
        p.forget(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue(p.swallow(KeyEvent.KEYCODE_BUTTON_A, down, 2))
        assertTrue(p.swallow(KeyEvent.KEYCODE_BUTTON_A, up, 0))
    }
}
