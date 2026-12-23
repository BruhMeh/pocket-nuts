package com.brumeh.pocketnuts

import androidx.compose.ui.focus.FocusDirection
import com.brumeh.pocketnuts.optimize.InfoStep
import com.brumeh.pocketnuts.optimize.infoStep
import org.junit.Assert.assertEquals
import org.junit.Test

class InfoStepTest {
    private val dirs = listOf(FocusDirection.Left, FocusDirection.Right, FocusDirection.Up, FocusDirection.Down)

    @Test fun rightOnTheRowReachesItsInfoButton() {
        assertEquals(InfoStep.INFO, infoStep(FocusDirection.Right, onInfo = false, rowFocusable = true, hasInfo = true))
        // Up, Down and Left on the row stay with Compose's search.
        listOf(FocusDirection.Left, FocusDirection.Up, FocusDirection.Down).forEach {
            assertEquals(InfoStep.NONE, infoStep(it, onInfo = false, rowFocusable = true, hasInfo = true))
        }
    }

    @Test fun fromTheInfoButtonLeftGoesBackAndUpDownMoveFromTheRow() {
        assertEquals(InfoStep.ROW, infoStep(FocusDirection.Left, onInfo = true, rowFocusable = true, hasInfo = true))
        assertEquals(InfoStep.ROW_THEN_MOVE, infoStep(FocusDirection.Up, onInfo = true, rowFocusable = true, hasInfo = true))
        assertEquals(InfoStep.ROW_THEN_MOVE, infoStep(FocusDirection.Down, onInfo = true, rowFocusable = true, hasInfo = true))
        // Right on the button: left to the page's row rule (nothing to its right on the row: no move).
        assertEquals(InfoStep.NONE, infoStep(FocusDirection.Right, onInfo = true, rowFocusable = true, hasInfo = true))
    }

    @Test fun anUnavailableRowLeavesItsButtonToComposesSearch() {
        dirs.forEach { assertEquals(InfoStep.NONE, infoStep(it, onInfo = true, rowFocusable = false, hasInfo = true)) }
    }

    @Test fun aRowWithoutInfoKeepsTodaysKeys() {
        dirs.forEach { assertEquals(InfoStep.NONE, infoStep(it, onInfo = false, rowFocusable = true, hasInfo = false)) }
    }
}
