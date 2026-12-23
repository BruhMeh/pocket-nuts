package com.brumeh.pocketnuts

import androidx.compose.ui.geometry.Rect
import com.brumeh.pocketnuts.ui.rightOnRow
import org.junit.Assert.assertEquals
import org.junit.Test

class RightOnRowTest {
    private val cancel = Rect(200f, 600f, 500f, 660f)

    @Test fun nothingOnTheRowMeansNoMove() {
        // Stacked confirm (MICRO 2): the action below, the Clock control switch up in the top bar, Refresh at the top right.
        val action = Rect(200f, 680f, 500f, 740f)
        val clockSwitch = Rect(700f, 0f, 940f, 72f)
        val refresh = Rect(880f, 0f, 950f, 72f)
        assertEquals(emptyList<Int>(), rightOnRow(cancel, listOf(action, clockSwitch, refresh)))
    }

    @Test fun theNearestControlToTheRightOnTheRow() {
        val action = Rect(520f, 600f, 820f, 660f)
        val farOnRow = Rect(840f, 610f, 900f, 650f)
        val left = Rect(20f, 600f, 180f, 660f)
        val hidden = Rect.Zero
        assertEquals(listOf(0, 1), rightOnRow(cancel, listOf(action, farOnRow, left, hidden)))
    }

    @Test fun aRowOnlyPartlyOverlappingStillCounts() {
        // A list item beside a pane control that is a little lower.
        assertEquals(listOf(0), rightOnRow(cancel, listOf(Rect(600f, 640f, 900f, 720f))))
    }
}
