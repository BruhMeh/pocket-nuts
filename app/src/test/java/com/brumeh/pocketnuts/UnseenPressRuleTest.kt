package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.aPressScroll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When A may press the focused control of a scrolled pane; pane 400 px, ring margin 10. */
class UnseenPressRuleTest {
    private fun at(top: Float, bottom: Float) = aPressScroll(400f, top, bottom, 10f)

    @Test fun wholeOrOnePixelOverIsPressed() {
        assertNull(at(0f, 100f))
        assertNull(at(300f, 400f))
        assertNull(at(-1f, 99f))
        assertNull(at(301f, 401f))
    }

    @Test fun partlyCutComesBackFirst() {
        assertEquals(-30f, at(-20f, 80f))
        assertEquals(30f, at(320f, 420f))
        // Fully out of view.
        assertEquals(-510f, at(-500f, -400f))
        assertEquals(210f, at(500f, 600f))
    }

    @Test fun tallerThanThePane() {
        // Covering half of the pane or more: pressed.
        assertNull(at(-100f, 500f))
        assertNull(at(200f, 900f))
        // A sliver: its top comes in.
        assertEquals(350f, at(350f, 1000f))
        assertEquals(-700f, at(-700f, 50f))
    }

    @Test fun aPaneThatCannotScrollThatWayLetsAPress() {
        // Cut by the page's end with the pane at its end: pressed, or it could never be used.
        assertNull(aPressScroll(400f, 320f, 420f, 10f, canForward = false))
        assertNull(aPressScroll(400f, -20f, 80f, 10f, canBack = false))
        // The other way still scrolls.
        assertEquals(-30f, aPressScroll(400f, -20f, 80f, 10f, canForward = false))
        assertNull(aPressScroll(400f, 350f, 1000f, 10f, canForward = false))
    }
}
