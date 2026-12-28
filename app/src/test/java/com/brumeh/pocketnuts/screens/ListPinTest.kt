package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Debloat's list beside the overview: reading which control has focus must not keep a row composed (a pinned row
 * made Down jump to it, a hundred rows on), and Down from the overview reaches the list however far it is scrolled.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListPinTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    /** Only where the list has a pane of its own beside the overview. */
    private fun device(test: Handheld.() -> Unit) {
        assumeTrue("the list beside the overview", size.land && size.w - Handheld.RAIL >= 660)
        screen(rule, name, size, lang, scale, test = test)
    }

    private fun Handheld.rows() = page().filter { s -> s.clickable && Handheld.preset().any { it in s.label.split(' ') } }

    /** Down from the overview into the list, then to its first app row. */
    private fun Handheld.toFirstRow() {
        open(DEBLOAT)
        repeat(20) { if (rows().none { it.focused }) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("Down never reaches an app row: ${focused()}", rows().any { it.focused })
    }

    @Test fun aRowLeftWithLeftIsNotKeptComposed() = device {
        toFirstRow()
        val first = focused()!!.label
        // Left reads the focused control (into the overview), Right comes back: to a row, or to the chips when they are
        // what sits beside the overview's button (longer labels push it down beside them), then Down to a row.
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        val chips = listOf("filter_all_count", "filter_caution", "filter_safe", "filter_removed_count").map { before(it) }
        assertTrue("Right did not come back to the list: ${focused()}", rows().any { it.focused } || chips.any { c -> focused()?.label?.startsWith(c) == true })
        repeat(6) { if (rows().none { it.focused }) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("Down from the chips never reaches a row: ${focused()}", rows().any { it.focused })
        press(KeyEvent.KEYCODE_DPAD_DOWN, 30)
        assertTrue("the first row is still composed 30 rows on: ${page().filter { it.label == first }}", page().none { it.label == first })
        // Down from the lowest row in view goes to the next one, not to a row kept from before.
        val names = rows().filter { it.whole }.sortedBy { it.shown.top }.map { it.label }
        val before = focused()!!.label
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val after = focused()!!.label
        assertTrue("Down from $before jumped to $after (in view: $names)", names.indexOf(after) < 0 || names.indexOf(after) <= names.indexOf(before) + 1)
    }

    @Test fun downFromTheOverviewReachesTheScrolledList() = device {
        toFirstRow()
        press(KeyEvent.KEYCODE_DPAD_DOWN, 30)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left did not go to the overview: ${focused()}", rows().none { it.focused })
        // Down to the overview's last control, then once more into the list.
        var was: String? = null
        repeat(12) { if (focused()?.label != was && rows().none { it.focused }) { was = focused()?.label; press(KeyEvent.KEYCODE_DPAD_DOWN) } }
        val f = focused()
        assertTrue("Down from the overview's end stays there: $f", rows().any { it.focused } || f?.label?.startsWith(before("filter_all_count")) == true)
        assertEquals("not whole: $f", true, f?.whole)
    }

    private fun Handheld.before(name: String) = raw(name).substringBefore("%").trim()

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} x{2}")
        fun windows() = Screens.windows("WIDE en 1.3")
    }
}
