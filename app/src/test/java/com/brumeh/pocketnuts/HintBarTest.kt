package com.brumeh.pocketnuts

import org.junit.Assert.assertEquals
import org.junit.Test

class HintBarTest {
    @Test fun theSetupShowsBackOnlyWhenOpenedFromHome() {
        assertEquals(R.string.hint_bar_setup, hintBar(confirm = false, screen = Screen.SETUP, setupFromHome = false))
        assertEquals(R.string.hint_bar_setup_back, hintBar(confirm = false, screen = Screen.SETUP, setupFromHome = true))
    }

    @Test fun withoutAnotherSectionThereIsNoL1R1() {
        assertEquals(R.string.hint_bar_setup_back, hintBar(confirm = false, screen = Screen.HOME, setupFromHome = false, sections = false))
        assertEquals(R.string.hint_bar_confirm, hintBar(confirm = true, screen = Screen.HOME, setupFromHome = false, sections = false))
        assertEquals(R.string.hint_bar_setup, hintBar(confirm = false, screen = Screen.SETUP, setupFromHome = false, sections = false))
    }

    @Test fun sectionsAndConfirmsAreUnchanged() {
        assertEquals(R.string.hint_bar, hintBar(confirm = false, screen = Screen.HOME, setupFromHome = true))
        assertEquals(R.string.hint_bar, hintBar(confirm = false, screen = Screen.BATTERY, setupFromHome = false))
        assertEquals(R.string.hint_bar_confirm, hintBar(confirm = true, screen = Screen.PERFORMANCE, setupFromHome = false))
        assertEquals(R.string.hint_bar_confirm, hintBar(confirm = true, screen = Screen.SETUP, setupFromHome = true))
    }
}
