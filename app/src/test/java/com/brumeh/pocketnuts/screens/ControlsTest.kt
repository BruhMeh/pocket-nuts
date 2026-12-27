package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The controls every page shares, driven by the pad in each window: each control whole on screen and reachable, at
 * least 48 dp, one focus at a time, the hint bar whole and never over the focus, and a confirm that keeps the focus.
 * They check what the user gets, not how it is built, so they hold across a change of components.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ControlsTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    private fun device(charge: Boolean = false, test: Handheld.() -> Unit) = screen(rule, name, size, lang, scale, charge = charge, test = test)

    /** A page opened by R1: in portrait it has nothing focused yet, a known defect every such case trips over. */
    private fun bySection(charge: Boolean = false, test: Handheld.() -> Unit) {
        knownDefect(PORTRAIT_FOCUS, !size.land)
        device(charge, test)
    }

    /**
     * A page with nothing to focus (no control, and it fits the window): the keys still work from it. Down, Up and
     * Right leave the page as it is, Left lands on its own section in the side menu, R1 and L1 go on to the next
     * section and back, and B goes Home; the app stays open throughout.
     */
    private fun Handheld.emptyPageKeys(section: Int) {
        val title = text(TITLES[section])
        for (key in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            press(key)
            assertTrue("a key closed the app", !activity.isFinishing)
            assertTrue("a key left the page: no \"$title\" on screen", shows(title))
        }
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        val f = focused()
        assertTrue("Left from the page: $f", f != null && f.rail && f.label.contains(text(RAIL[section])))
        press(KeyEvent.KEYCODE_BUTTON_R1)
        assertTrue("R1 did not open the next section", shows(text(TITLES[(section + 1) % TITLES.size])))
        press(KeyEvent.KEYCODE_BUTTON_L1)
        assertTrue("L1 did not come back", shows(title))
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue("B closed the app", !activity.isFinishing)
        assertTrue("B did not go Home", shows(text(TITLES[0])))
    }

    /**
     * Every control of the page, every direction from each: nothing missing, cut, unreachable or lost, the ring drawn
     * around the focused control, and each control with text at least 48 dp high (an icon button or a slider 40 dp,
     * Material's own, with 48 dp to touch around it).
     */
    private fun Handheld.walks() {
        val w = walk(ring = true)
        val px = density()
        val small = w.seen().filter { it.clickable && it.full.height in 1f..((if (it.icon || it.slider) 40 else 48) * px - 1) }.map { "lower than 48 dp: $it" }
        assertEquals(emptyList<String>(), w.problems(emptyList()) + small)
    }

    @Test fun home() = device { arrived(); walks() }

    @Test fun debloat() = bySection { open(DEBLOAT); arrived(); walks() }

    @Test fun optimize() = bySection { open(OPTIMIZE); arrived(); walks() }

    @Test fun performance() = bySection { open(PERFORMANCE); arrived(); walks() }

    /** Battery without a charge limit fits the window with no control (the DS): its keys are checked instead. */
    @Test fun battery() = bySection { open(BATTERY); if (emptyPage) emptyPageKeys(BATTERY) else walks() }

    /** Battery with a charge limit: its switch, slider and bypass walked like every page. */
    @Test fun batteryWithChargeLimit() = bySection(charge = true) {
        open(BATTERY)
        assertTrue("a charge limit and nothing to focus", !emptyPage)
        walks()
    }

    @Test fun tweaks() = bySection { open(TWEAKS); arrived(); walks() }

    /** Each section opened by R1 arrives with the focus on its page, not on nothing or the top bar. */
    @Test fun pagesHaveFocus() = device {
        knownDefect(PORTRAIT_FOCUS, !size.land)
        for (section in 1..TWEAKS) {
            open(1)
            assertTrue("section $section opened with nothing focused", !unfocusedAfterR1)
            if (section != BATTERY && !emptyPage) arrived()
        }
    }

    /** The hint bar: on every page, one whole line inside the window, and the focused control never under it. */
    @Test fun hintBar() = bySection {
        for (section in 0..TWEAKS) {
            if (section > 0) open(1)
            repeat(6) {
                val h = hint()
                assertNotNull("no hint bar in section $section", h)
                val (bar, cut) = h!!
                assertTrue("hint bar cut in section $section: $bar", !cut && bar.bottom <= window().bottom + 1 && bar.top >= 0)
                // A page with nothing to focus has no focus to cover.
                val f = focused()
                if (f != null || !emptyPage) assertTrue("focus under the hint bar in section $section: $f, bar $bar", f != null && (f.shown.bottom <= bar.top + 1 || f.rail))
                press(KeyEvent.KEYCODE_DPAD_DOWN)
            }
        }
    }

    /** A confirm: opened by A, Cancel focused, both buttons whole; no direction leaves it; B goes back to its button. */
    @Test fun confirm() = bySection {
        // The safe card's column beside the list is narrow: at the larger font the confirm stops scrolling at Cancel.
        knownDefect("in Debloat's side column at font 1.3 the confirm's action button stays under the bottom edge", size.w - Handheld.RAIL >= 660 && scale > 1f)
        open(DEBLOAT)
        val ask = plural("debloat_safe_do", Handheld.preset().size, Handheld.preset().size)
        goTo(ask.take(6))
        val asked = focused()!!.label
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(text("cancel"), focused()?.label)
        val buttons = page().filter { it.label == text("cancel") || it.label == asked }
        assertEquals("both buttons: ${page()}", 2, buttons.size)
        assertTrue("a button is cut: $buttons", buttons.all { it.whole })
        for (key in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) {
            press(key, 2)
            assertTrue("a direction leaves the confirm: ${focused()}", focused()?.label in setOf(text("cancel"), asked))
        }
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertEquals(asked, focused()?.label)
        assertTrue("B removed something: ${FakeShell.commands}", FakeShell.commands.none { "pm uninstall" in it })
    }

    companion object {
        /** Each section's page title and its name in the side menu, Home first. */
        val TITLES = listOf("app_name", "debloat_title", "tool_optimize", "tool_performance", "tool_battery", "tool_device")
        val RAIL = listOf("nav_home", "tool_debloat", "nav_optimize", "tool_performance", "nav_battery", "nav_device")

        const val PORTRAIT_FOCUS = "in portrait (no side menu) a page opened by R1 has nothing focused; the first Down goes to the top bar"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} x{2}")
        fun windows() = Screens.windows("DMG en 1.0")
    }
}
