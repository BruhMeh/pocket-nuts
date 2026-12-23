package com.brumeh.pocketnuts

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.brumeh.pocketnuts.ui.onScreenOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class OnScreenOrderTest {
    private val page = Rect(144f, 0f, 1240f, 1026f)
    private val bar = 144f

    private fun order(rects: List<Rect>, start: Int?) = onScreenOrder(rects, rects.map { Size(it.width, it.height) }, page, bar, start)

    @Test fun thePagesStartWinsWhenWholeOnScreen() {
        val rows = listOf(Rect(200f, 300f, 1200f, 400f), Rect(200f, 500f, 1200f, 600f))
        assertEquals(listOf(1, 0), order(rows, start = 1))
        assertEquals(listOf(0, 1), order(rows, start = null))
    }

    @Test fun clippedControlsAndTheTopBarDoNotCount() {
        val refresh = Rect(1123f, 0f, 1231f, 108f)
        val startScrolledOff = Rect(200f, 0f, 700f, 40f) // clipped by the pane: 40 of its 110 px show
        val row = Rect(200f, 600f, 1200f, 700f)
        val full = listOf(Size(108f, 108f), Size(500f, 110f), Size(1000f, 100f))
        assertEquals(listOf(2), onScreenOrder(listOf(refresh, startScrolledOff, row), full, page, bar, start = 1))
    }

    @Test fun aNamedStartThatNeverHadFocusWinsWhenWholeOnScreen() {
        // Back by B after a tap on Tweaks: the tiles, then the named start (Tweaks' place) added last.
        val debloat = Rect(200f, 300f, 700f, 400f)
        val tweaks = Rect(200f, 700f, 700f, 800f)
        assertEquals(listOf(2, 0, 1), order(listOf(debloat, tweaks, tweaks), start = 2))
        // Cut by the hint bar: the topmost whole control instead.
        val cut = Rect(200f, 990f, 700f, 1026f)
        assertEquals(listOf(0), onScreenOrder(listOf(debloat, cut), listOf(Size(500f, 100f), Size(500f, 100f)), page, bar, start = 1))
    }

    @Test fun topToBottomThenLeftToRight() {
        val right = Rect(700f, 300f, 1200f, 400f)
        val left = Rect(200f, 300f, 650f, 400f)
        val below = Rect(200f, 500f, 1200f, 600f)
        assertEquals(listOf(1, 0, 2), order(listOf(right, left, below), start = null))
    }
}
