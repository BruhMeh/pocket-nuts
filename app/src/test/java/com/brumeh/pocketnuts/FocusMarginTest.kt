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

    @Test fun aLabelTooWideForItsChipTakesAChipFromTheRow() {
        // 312 dp row, three chips: 104 dp each fit, but a 70 dp label needs 70 + 52 = 122 dp with its check.
        assertEquals(3, chipsPerRow(312f + 32f, 3, maxOf(104f, 40f + 52f), 16f))
        assertEquals(2, chipsPerRow(312f + 32f, 3, maxOf(104f, 70f + 52f), 16f))
    }

    @Test fun confirmButtonsStackWhenALabelNeedsTwoLines() {
        // 300 dp row: (300 - 16) / 2 - 50 = 92 dp of label each.
        assertEquals(true, sideBySide(listOf(50f, 92f), 300f, 16f, 50f))
        assertEquals(false, sideBySide(listOf(50f, 130f), 300f, 16f, 50f))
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
