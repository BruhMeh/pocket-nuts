package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.PocketNutsApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A profile's limits: moving one away from the preset leaves the page, and the slider under the ring, where they were. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfilePaneTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    @Test fun aSliderStaysWhereItIs() = screen(rule, name, size, lang, scale, prefs = { FakeShell.answers = LivePaneTest.HARDWARE }) {
        open(PERFORMANCE)
        val each = text("tdp_adjust_each")
        until("the limits are read") { texts().any { (t, _, _) -> t.startsWith(each) } }
        goTo(each)
        press(KeyEvent.KEYCODE_BUTTON_A)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val before = focused()
        assertTrue("on a slider: $before", before?.slider == true)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        val tdp = (activity.application as PocketNutsApp).tdp
        until("the limit is kept") { tdp.settings.value.default.cpu.isNotEmpty() }
        settle()
        val after = focused()
        assertTrue("on the slider: $after", after?.slider == true)
        assertEquals(before!!.full.top, after!!.full.top, 1f)
        assertTrue("no chip for it: ${page()}", page().none { it.label == text("tdp_preset_custom") })
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        // At 1.0: larger, a slider's name can lose a line itself as its value gets shorter.
        fun windows() = Screens.windows("BLOCK en 1.0,BLOCK pt-rBR 1.0,MICRO es 1.0,VERT en 1.0")
    }
}
