package com.brumeh.pocketnuts

import android.view.KeyEvent
import com.brumeh.pocketnuts.ui.PressTracker
import com.brumeh.pocketnuts.ui.movesOrClicks
import com.brumeh.pocketnuts.ui.tooSoon
import com.brumeh.pocketnuts.ui.heldWhilePlacing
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

    /** What route() does with a key before the page: an unseen press's rest, then a press too soon after a placing. */
    private fun PressTracker.eats(code: Int, action: Int, repeat: Int, downTime: Long, placedAt: Long?): Boolean {
        if (swallow(code, action, repeat)) return true
        if (tooSoon(code, downTime, placedAt)) { forget(code); return true }
        return false
    }

    @Test fun aClickPressedBeforeOrRightAfterAPlacingIsTooSoon() {
        val a = KeyEvent.KEYCODE_BUTTON_A
        val placed = 10_000L
        // Pressed before the placement: too soon as well (its down was pressed before the section was composed).
        assertTrue(tooSoon(a, placed - 1, placed))
        assertTrue(tooSoon(a, placed - 5_000, placed))
        // Inside the window, for every click key.
        assertTrue(tooSoon(a, placed, placed))
        assertTrue(tooSoon(a, placed + 250, placed))
        assertTrue(tooSoon(center, placed + 349, placed))
        assertTrue(tooSoon(KeyEvent.KEYCODE_ENTER, placed + 100, placed))
        // At its end the press acts.
        assertFalse(tooSoon(a, placed + 350, placed))
        // Moves and B act at once; nothing placed yet: nothing is too soon.
        assertFalse(tooSoon(dpadDown, placed + 10, placed))
        assertFalse(tooSoon(KeyEvent.KEYCODE_BUTTON_B, placed - 10, placed))
        assertFalse(tooSoon(a, placed + 10, null))
        // A key with no down time (an on-screen keyboard's Enter or Space) is not judged.
        assertFalse(tooSoon(KeyEvent.KEYCODE_ENTER, 0L, placed))
        assertFalse(tooSoon(KeyEvent.KEYCODE_SPACE, 0L, placed))
        assertFalse(tooSoon(center, 0L, placed))
    }

    @Test fun aTooSoonPressIsDeadToItsEnd() {
        val p = PressTracker()
        val a = KeyEvent.KEYCODE_BUTTON_A
        // The window consumes the down and forgets the press.
        assertTrue(p.eats(a, down, 0, 10_100L, 10_000L))
        // Its repeats and its up go nowhere, even once the window is over.
        assertTrue(p.eats(a, down, 1, 10_100L, 10_000L))
        assertTrue(p.eats(a, up, 0, 10_100L, 10_000L))
        // The next press acts.
        assertFalse(p.eats(a, down, 0, 10_600L, 10_000L))
        assertFalse(p.eats(a, up, 0, 10_600L, 10_000L))
    }

    @Test fun theUpOfASecondAPressedOnTheRailIsTooSoon() {
        val p = PressTracker()
        val a = KeyEvent.KEYCODE_BUTTON_A
        // The first A opens the section on its up; the start is placed after it.
        assertFalse(p.eats(a, down, 0, 1_000L, null))
        assertFalse(p.eats(center, down, 0, 1_000L, null))
        assertFalse(p.eats(a, up, 0, 1_000L, null))
        assertFalse(p.eats(center, up, 0, 1_000L, null))
        // The second A's down reaches the rail item (A unhandled, then its DPAD_CENTER fallback, same down time).
        assertFalse(p.eats(a, down, 0, 1_080L, null))
        assertFalse(p.eats(center, down, 0, 1_080L, null))
        val placed = 1_100L
        // Its up comes once the start is placed: A's up is eaten, so Android cancels the fallback with an up
        // that keeps the down time, and that one is eaten too.
        assertTrue(p.eats(a, up, 0, 1_080L, placed))
        assertTrue(p.eats(center, up, 0, 1_080L, placed))
        // A fresh press 350 ms after the placing acts, down and up.
        assertFalse(p.eats(a, down, 0, placed + 350, placed))
        assertFalse(p.eats(center, down, 0, placed + 350, placed))
        assertFalse(p.eats(a, up, 0, placed + 350, placed))
        assertFalse(p.eats(center, up, 0, placed + 350, placed))
    }

    @Test fun aSecondAPressedWhileTheSectionWasComposingIsDeadToItsEnd() {
        val p = PressTracker()
        val a = KeyEvent.KEYCODE_BUTTON_A
        val placed = 2_000L
        // Pressed at 1 950, dispatched after the placing: eaten whole, so Android sends no fallback.
        assertTrue(p.eats(a, down, 0, 1_950L, placed))
        assertTrue(p.eats(a, down, 1, 1_950L, placed))
        assertTrue(p.eats(a, up, 0, 1_950L, placed))
    }

    @Test fun aPressWithNoPlacingInBetweenIsNeverEaten() {
        val p = PressTracker()
        val placed = 1_000L
        // Held for seconds on a control placed long before: down, repeats and up all act.
        assertFalse(p.eats(center, down, 0, 5_000L, placed))
        for (r in 1..40) assertFalse(p.eats(center, down, r, 5_000L, placed))
        assertFalse(p.eats(center, up, 0, 5_000L, placed))
    }

    @Test fun aClickIsHeldForTheWholePlacingAMoveOnlyWhileTheStartIsOnItsWay() {
        val a = KeyEvent.KEYCODE_BUTTON_A
        fun held(code: Int, placing: Boolean = true, railOpen: Boolean = false, loading: Boolean = false, named: Boolean = false) =
            heldWhilePlacing(code, placing, railOpen, loading, named)
        // Loading: both held.
        assertTrue(held(a, loading = true))
        assertTrue(held(dpadDown, loading = true))
        // Loaded, no start named, placing still waiting (Battery with a charge limit): the click held, the move answers.
        assertTrue(held(a))
        assertTrue(held(center))
        assertFalse(held(dpadDown))
        // Loaded with a start named: both held.
        assertTrue(held(a, named = true))
        assertTrue(held(dpadDown, named = true))
        // The rail open, or the placing over: nothing held.
        assertFalse(held(a, railOpen = true, loading = true))
        assertFalse(held(a, placing = false, loading = true, named = true))
        // B, L1/R1 are never held.
        assertFalse(held(KeyEvent.KEYCODE_BUTTON_B, loading = true))
        assertFalse(held(KeyEvent.KEYCODE_BUTTON_R1, named = true))
    }

    @Test fun aSecondPlacingThatFindsItsStartFocusedHoldsNothing() {
        val a = KeyEvent.KEYCODE_BUTTON_A
        fun held(code: Int, loading: Boolean = false, startFocused: Boolean) =
            heldWhilePlacing(code, placing = true, railOpen = false, loading = loading, named = true, startFocused = startFocused)
        // Loaded, the start named again and already focused (the ring shows): A and moves answer at once.
        assertFalse(held(a, startFocused = true))
        assertFalse(held(dpadDown, startFocused = true))
        // A start swapped for one that has no focus yet: held as before.
        assertTrue(held(a, startFocused = false))
        assertTrue(held(dpadDown, startFocused = false))
        // Still loading: held even with the old start focused, the page may swap it.
        assertTrue(held(a, loading = true, startFocused = true))
        assertTrue(held(dpadDown, loading = true, startFocused = true))
    }
}
