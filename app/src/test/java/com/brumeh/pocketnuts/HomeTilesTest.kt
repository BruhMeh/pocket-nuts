package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.Mark
import com.brumeh.pocketnuts.tdp.ChargeIssue
import com.brumeh.pocketnuts.ui.chargeMark
import com.brumeh.pocketnuts.ui.mark
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTilesTest {
    @Test fun aToolsStateIconSaysHowMuchOfItsJobIsDone() {
        assertEquals(Mark.DONE, mark(91, 91))
        assertEquals(Mark.PARTLY, mark(12, 16))
        assertEquals(Mark.OFF, mark(0, 16))
        // Not read yet, or nothing to do on this model: no icon.
        assertEquals(Mark.NONE, mark(null, 16))
        assertEquals(Mark.NONE, mark(0, 0))
        // The charge limit is only done while it works.
        assertEquals(Mark.DONE, chargeMark(enabled = true, issue = null))
        assertEquals(Mark.PARTLY, chargeMark(enabled = true, issue = ChargeIssue.NOT_HELD))
        assertEquals(Mark.OFF, chargeMark(enabled = true, issue = ChargeIssue.NO_ACCESS))
        assertEquals(Mark.OFF, chargeMark(enabled = false, issue = ChargeIssue.NOT_HELD))
        assertEquals(Mark.OFF, chargeMark(enabled = false, issue = ChargeIssue.UNSUPPORTED))
        // Turning the limit off is what releases charging, so that is when this one has to show.
        assertEquals(Mark.PARTLY, chargeMark(enabled = false, issue = ChargeIssue.NOT_RESUMED))
    }
}
