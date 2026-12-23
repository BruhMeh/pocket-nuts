package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.FocusBand
import com.brumeh.pocketnuts.ui.RingDp
import com.brumeh.pocketnuts.ui.RingGap
import com.brumeh.pocketnuts.ui.chipsPerRow
import com.brumeh.pocketnuts.ui.dpadScrollStep
import com.brumeh.pocketnuts.ui.focusScale
import com.brumeh.pocketnuts.ui.sideBySide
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

    @Test fun aPageThatOpensScrollsUntilTheRingShowsToo() {
        // Its first control ends at the pane's edge: the ring outside it was drawn under the hint bar.
        assertEquals(RingDp.REACH, marginScroll(432f, 48f, 480f, RingDp.REACH))
        assertEquals(0f, marginScroll(420f, 48f, 480f, RingDp.REACH))
    }

    @Test fun aTallControlGetsLessMarginAndKeepsItsTop() {
        // 400 px tall: only (480 - 400) / 2 = 40 px fit on each side.
        assertEquals(-30f, scroll(10f, 400f))
        // Taller than the viewport: its top edge goes to the top.
        assertEquals(100f, scroll(100f, 600f))
    }

    @Test fun haloStartsAtTheRingAndStopsShortOfTheNextControl() {
        assertEquals(RingDp.RING_AT + RingDp.RING / 2, RingDp.HALO_AT - RingDp.HALO / 2)
        assertEquals(10f, RingDp.HALO_AT + RingDp.HALO / 2)
        assertEquals(12f, RingDp.REACH)
        assertEquals(4f, RingGap.value - RingDp.REACH)
    }

    @Test fun focusGrowsAtMostTwoDpASideAndFourPercent() {
        // 1000 px wide, 2 px allowed a side: 1000 * (s - 1) / 2 = 2.
        assertEquals(2f, 1000f * (focusScale(1000f, 2f) - 1f) / 2f, 1e-3f)
        assertEquals(1.04f, focusScale(40f, 2f), 1e-6f)
    }

    @Test fun threeChipsFitARowOnlyWithTheirRingGaps() {
        assertEquals(3, chipsPerRow(344f, 3, 104f, 16f))
        // One dp short: two rows, balanced 2 + 1.
        assertEquals(2, chipsPerRow(343f, 3, 104f, 16f))
        // Four that fit three a row become two and two.
        assertEquals(2, chipsPerRow(400f, 4, 104f, 16f))
    }

    @Test fun aRowHoldsAsManyMeasuredChipsAsTrulyFit() {
        // Widest chip as measured (selected, with its check) or the 104 dp floor, 16 dp apart.
        // Short labels: four at the floor fit 4 x 104 + 3 x 16 = 464 dp.
        assertEquals(4, chipsPerRow(488f, 4, maxOf(104f, 90f), 16f))
        // A 118 dp chip needs 520 dp for four; three would leave one alone, so two and two.
        assertEquals(2, chipsPerRow(488f, 4, maxOf(104f, 118f), 16f))
        // Two that fit stay two a row, never one.
        assertEquals(2, chipsPerRow(247f, 4, maxOf(104f, 115.5f), 16f))
        assertEquals(1, chipsPerRow(247f, 4, maxOf(104f, 116f), 16f))
        // Five that fit two a row: 2, 2, 1.
        assertEquals(2, chipsPerRow(279f, 5, maxOf(104f, 120f), 16f))
    }

    @Test fun confirmButtonsStackWhenTheWidestDoesNotFitHalfTheRow() {
        // 279 dp row: each button gets (279 - 16) / 2 = 131.5 dp.
        assertEquals(true, sideBySide(131.5f, 279f, 16f))
        assertEquals(false, sideBySide(132f, 279f, 16f))
    }

    @Test fun aCardBandCoversItsFirstControlAConfirmBandEveryOne() {
        val card = FocusBand(everyControl = false)
        val a = Any(); val b = Any()
        card.claim(a); card.claim(b)
        assertEquals(true, card.covers(a))
        assertEquals(false, card.covers(b))
        card.release(a)
        assertEquals(false, card.covers(a))
        val confirm = FocusBand(everyControl = true)
        assertEquals(true, confirm.covers(b))
    }

    @Test fun downWithNothingBelowScrollsTwoThirdsPastTheLastControl() {
        // Focus in the top bar, or on the last control already at the edge: still two thirds, so
        // text below the last control is reachable (the scroll state stops at the end).
        assertEquals(320f, dpadScrollStep(480f, -60f, -12f, down = true, margin = 16f))
        assertEquals(320f, dpadScrollStep(480f, 8f, 56f, down = true, margin = 16f))
        assertEquals(320f, dpadScrollStep(480f, 380f, 428f, down = false, margin = 16f))
    }
}
