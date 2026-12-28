package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.device.DeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Send device report opens its choices in place: the first one has the ring and all of them are in view. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendReportTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    /** [below]: reached from the page's end, so the button lies near the top. [hero]: an unknown model's own button. */
    private fun opens(root: Boolean, below: Boolean, hero: Boolean = false) =
        screen(rule, name, size, lang, scale, info = if (hero) UNKNOWN else Handheld.DMG_INFO, prefs = { FakeShell.on = root }) {
            val send = text("send_report")
            // With access unread the hero has a chip less and Home a card less.
            until("access is checked") { (activity.application as com.brumeh.pocketnuts.PocketNutsApp).shell.status.value.checked }
            settle()
            fun on() = focused()?.label?.contains(send) == true
            if (below) press(KeyEvent.KEYCODE_DPAD_DOWN, 14)
            else if (hero) press(KeyEvent.KEYCODE_DPAD_UP, 6)
            // In Help the button is beside Report a bug on a wide window.
            repeat(14) {
                if (!on()) {
                    if (focused()?.label == text("report_bug")) press(KeyEvent.KEYCODE_DPAD_RIGHT)
                    if (!on()) press(if (below) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN)
                }
            }
            assertTrue("on the button: ${focused()}", on())
            frames(400)
            press(KeyEvent.KEYCODE_BUTTON_A)
            val choices = listOfNotNull("share_report", "save_report", "open_issue".takeIf { !hero }, "cancel").map(::text)
            assertEquals(choices[0], focused()?.label)
            choices.forEach { c -> assertTrue("$c in view: ${page()}", page().any { it.label == c && it.whole }) }
            press(KeyEvent.KEYCODE_BUTTON_B)
            assertTrue("back on the button: ${focused()}", on() && focused()!!.whole)
        }

    @Test fun fromAbove() = opens(root = true, below = false)
    @Test fun fromBelow() = opens(root = true, below = true)
    @Test fun fromBelowWithoutAccess() = opens(root = false, below = true)
    @Test fun unknownModel() = opens(root = true, below = false, hero = true)
    @Test fun unknownModelWithoutAccess() = opens(root = false, below = false, hero = true)

    companion object {
        private val UNKNOWN = DeviceInfo("AYANEO", "AYANEO", "Pocket X", "PocketX", "PocketX", "SG8275", "13", 33, "test")

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun windows() = Screens.windows("BLOCK en 1.0,MICRO pt-rBR 1.0,BLOCK pt-rBR 1.3")
    }
}
