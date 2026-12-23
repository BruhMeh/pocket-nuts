package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.ui.HomeStart
import com.brumeh.pocketnuts.ui.homeStart
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeStartTest {
    // Debloat, Optimize, Performance, Battery, Tweaks, Settings backup.
    private val all = List(6) { true }
    private val noAccess = listOf(false, false, false, false, false, true)

    @Test fun withoutAccessTheGuideStartsNotTheLastTile() {
        assertEquals(HomeStart(null, false), homeStart(hasShell = false, opens = noAccess, columns = 2))
        assertEquals(HomeStart(null, false), homeStart(hasShell = false, opens = noAccess, columns = 3))
    }

    @Test fun withAccessTheFirstTileThatOpensHoldsHomeAtItsTop() {
        assertEquals(HomeStart(0, true), homeStart(hasShell = true, opens = all, columns = 2))
        // Debloat without a preset: Optimize, still in the first row.
        assertEquals(HomeStart(1, true), homeStart(hasShell = true, opens = listOf(false) + List(5) { true }, columns = 2))
    }

    @Test fun aStartBelowTheFirstRowDoesNotScrollHomeToTheTop() {
        assertEquals(HomeStart(2, false), homeStart(hasShell = true, opens = listOf(false, false) + List(4) { true }, columns = 2))
        assertEquals(HomeStart(2, true), homeStart(hasShell = true, opens = listOf(false, false) + List(4) { true }, columns = 3))
    }

    @Test fun backFromASectionStartsOnTheTileThatOpenedIt() {
        // Battery (index 3) on two columns: second row, Home is not held at its top.
        assertEquals(HomeStart(3, false), homeStart(hasShell = true, opens = all, columns = 2, back = 3))
        // Optimize, first row: held at the top as the first tile is, unless a card sits above.
        assertEquals(HomeStart(1, true), homeStart(hasShell = true, opens = all, columns = 2, back = 1))
        assertEquals(HomeStart(1, false), homeStart(hasShell = true, opens = all, columns = 2, cardsAbove = true, back = 1))
    }

    @Test fun aTileThatNoLongerOpensGivesHomesStart() {
        val batteryOff = listOf(true, true, true, false, true, true)
        assertEquals(HomeStart(0, true), homeStart(hasShell = true, opens = batteryOff, columns = 2, back = 3))
        assertEquals(HomeStart(0, true), homeStart(hasShell = true, opens = all, columns = 2, back = 9))
        // Access lost meanwhile: the guide.
        assertEquals(HomeStart(null, false), homeStart(hasShell = false, opens = noAccess, columns = 2, back = 3))
    }

    @Test fun aCardAboveTheTilesKeepsHomeFromScrollingToItsTop() =
        // MICRO 2 without Shizuku: the access card sits between the hero and the tiles.
        assertEquals(HomeStart(0, false), homeStart(hasShell = true, opens = all, columns = 2, cardsAbove = true))
}
