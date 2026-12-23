package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.neighbourAfterRemoval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NeighbourTest {
    private val profiles = listOf<String?>(null, "a.game", "b.game", "c.game")

    @Test fun theNextItemFirst() = assertEquals("c.game", neighbourAfterRemoval(profiles, "b.game"))

    @Test fun thePreviousOneAtTheEnd() = assertEquals("b.game", neighbourAfterRemoval(profiles, "c.game"))

    @Test fun theOnlyGameLeavesDefault() = assertEquals(null as String?, neighbourAfterRemoval(listOf<String?>(null, "a.game"), "a.game"))

    @Test fun noneWhenNothingIsLeftOrItWasNotThere() {
        assertNull(neighbourAfterRemoval(listOf("x"), "x"))
        assertNull(neighbourAfterRemoval(listOf("x"), "y"))
    }
}
