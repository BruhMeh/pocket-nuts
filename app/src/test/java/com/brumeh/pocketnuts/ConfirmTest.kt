package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.Confirm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmTest {
    @Test fun theActionRunsOnlyFromTheBlock() {
        val c = Confirm()
        var runs = 0
        c.ask()
        assertTrue(c.open)
        c.cancel()
        assertFalse(c.open)
        assertEquals(0, runs)
        c.ask()
        c.confirm { runs++ }
        assertFalse(c.open)
        assertEquals(1, runs)
    }
}
