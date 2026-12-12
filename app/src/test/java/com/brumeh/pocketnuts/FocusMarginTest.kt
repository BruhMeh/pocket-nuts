package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.marginScroll
import org.junit.Assert.assertEquals
import org.junit.Test

class FocusMarginTest {
    // A 480 px viewport, 48 px rows, 64 px of context wanted around the focused one.
    private fun scroll(offset: Float, size: Float = 48f) = marginScroll(offset, size, 480f, 64f)

    @Test fun keepsContextAboveAndBelowTheFocusedControl() {
        assertEquals(0f, scroll(200f))
        // Just under the top edge: scroll up until 64 px above it show (the card's title).
        assertEquals(-54f, scroll(10f))
        // Near the bottom: scroll down until 64 px below it show.
        assertEquals(52f, scroll(420f))
    }

    @Test fun aTallControlGetsLessMarginAndKeepsItsTop() {
        // 400 px tall: only (480 - 400) / 2 = 40 px fit on each side.
        assertEquals(-30f, scroll(10f, 400f))
        // Taller than the viewport: its top edge goes to the top.
        assertEquals(100f, scroll(100f, 600f))
    }
}
