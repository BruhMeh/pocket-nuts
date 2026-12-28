package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.PocketNutsApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A never presses a control scrolled out of view: it brings it back, and the next A presses. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnseenPressTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    private fun limitOn() = (RuntimeEnvironment.getApplication() as PocketNutsApp).tdp.settings.value.charge.enabled

    @Test fun batteryLimitScrolledAwayIsBroughtBackNotPressed() = screen(rule, name, size, lang, scale, charge = true) {
        open(BATTERY)
        val limit = focused()!!.label
        val before = limitOn()
        // Down at the last control scrolls the page; the focus stays on the switch, now out of view.
        press(KeyEvent.KEYCODE_DPAD_DOWN, 2)
        frames(500)
        assertTrue("the switch is still in view: ${focused()}", focused()?.label == limit && focused()?.whole == false)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals("the first A changed the limit", before, limitOn())
        assertTrue("the switch did not come back whole: ${focused()}", focused()?.label == limit && focused()?.whole == true)
        frames(400)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertNotEquals("the second A did not press", before, limitOn())
    }

    /** A stop that is only text (Battery's page without a charge limit, taller than the screen): A neither presses nor scrolls. */
    @Test fun aTextStopTakesNoA() = screen(rule, name, size, lang, scale) {
        open(BATTERY)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        frames(500)
        val before = page().map { it.label to it.full }
        val limit = limitOn()
        press(KeyEvent.KEYCODE_BUTTON_A)
        frames(500)
        assertEquals("A moved the page", before, page().map { it.label to it.full })
        assertEquals(limit, limitOn())
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} x{2}")
        fun windows() = Screens.windows("DMG en 1.0")
    }
}
