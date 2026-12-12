package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.Mark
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
    }
}
