package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Performance's Live has no control: the D-pad still goes into it and shows all of it. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LivePaneTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    private fun Handheld.end() = texts().firstOrNull { (t, _, _) -> "GPU" in t && "Adreno" in t }

    @Test fun scrollsToItsEndAndComesBack() = screen(rule, name, size, lang, scale, prefs = { FakeShell.answers = HARDWARE }) {
        open(PERFORMANCE)
        val live = text("tdp_live")
        goTo(live)
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the clocks are read") { end() != null }
        assertEquals("the second card already in view: nothing to test", false, end()!!.third)
        assertTrue("in the pane: ${focused()}", focused()?.clickable == false && focused()?.rail == false)
        press(KeyEvent.KEYCODE_DPAD_DOWN, 6)
        assertTrue("the last line in view: ${texts()}", end()!!.third)
        fun start() = texts().any { (t, r, whole) -> t == live && whole && r.left > 240 * density() }
        // Up shows the start again before it leaves the pane.
        repeat(4) { if (!start()) press(KeyEvent.KEYCODE_DPAD_UP) }
        assertTrue("the first card's title in view: ${texts()}", start())
        assertTrue("still in the pane: ${focused()}", focused()?.clickable == false)
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Left: ${focused()}", focused()?.label?.startsWith(live) == true)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue("B: ${focused()}", focused()?.label?.startsWith(live) == true)
    }

    companion object {
        /** Three CPU clusters and a GPU, as the clock tables and the live reading are answered. */
        private val HARDWARE = mapOf(
            "scaling_available_frequencies" to listOf("0" to "0 1 2", "3" to "3 4 5 6", "7" to "7").joinToString("\n") { (id, cpus) ->
                "cpu|id=$id|cpus=$cpus|gov=walt|hwmin=307200|hwmax=2016000|curmin=307200|curmax=2016000|avail=307200 2016000"
            } + "\ngpu|model=Adreno740v2|freqs=680000000 220000000|max=680000000|maxlvl=0|minlvl=1",
            "scaling_cur_freq" to listOf(0, 3, 7).joinToString("\n") {
                "/sys/devices/system/cpu/cpufreq/policy$it/scaling_cur_freq:1000000\n/sys/devices/system/cpu/cpufreq/policy$it/scaling_max_freq:2016000"
            } + "\n/sys/class/kgsl/kgsl-3d0/gpuclk:220000000",
        )

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun windows() = Screens.windows("BLOCK en 1.0,BLOCK pt-rBR 1.3,MICRO es 1.0")
    }
}
