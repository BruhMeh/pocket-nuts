package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.device.HardwareSnapshot
import com.brumeh.pocketnuts.tdp.PerformanceUiState
import com.brumeh.pocketnuts.tdp.PerformanceViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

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

    /** With all of it in view there is nothing to go in for: the ring stays on the list item. */
    @Test fun aStopOnlyWhileItScrolls() = screen(rule, name, size, lang, scale, prefs = { FakeShell.answers = HARDWARE }) {
        open(PERFORMANCE)
        val live = text("tdp_live")
        goTo(live)
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the clocks are read") { end() != null }
        press(KeyEvent.KEYCODE_BUTTON_B)
        val vm = androidx.lifecycle.ViewModelProvider(activity)[PerformanceViewModel::class.java]
        val state = ReflectionHelpers.getField<MutableStateFlow<PerformanceUiState>>(vm, "_state")
        val full = state.value.hw!!
        fun show(hw: HardwareSnapshot) { state.update { it.copy(hw = hw) }; settle(); frames(400) }
        fun onItem() = focused()?.label?.startsWith(live) == true
        fun inPane() = focused()?.let { !it.clickable && !it.rail } == true
        val short = full.copy(cpu = emptyList(), gpu = null)
        show(short)
        // With a large font even the least there is to show is taller than the smallest pages.
        org.junit.Assume.assumeTrue(scale == 1f)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("all in view: ${focused()}", onItem())
        show(full)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("taller than the page: ${focused()}", inPane())
        show(short)
        assertTrue("the focus is kept: ${focused()}", inPane())
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue("B: ${focused()}", onItem())
    }

    /** From a profile's long page straight to a Live that fits: the ring stays in sight, whichever way the pane is asked for. */
    private fun fromALongPage(key: Int) = screen(rule, name, size, lang, scale, prefs = { FakeShell.answers = HARDWARE }) {
        org.junit.Assume.assumeTrue(scale == 1f)
        open(PERFORMANCE)
        val vm = androidx.lifecycle.ViewModelProvider(activity)[PerformanceViewModel::class.java]
        val state = ReflectionHelpers.getField<MutableStateFlow<PerformanceUiState>>(vm, "_state")
        state.update { it.copy(hw = it.hw!!.copy(cpu = emptyList(), gpu = null)) }
        settle()
        goTo(text("tdp_live"))
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("A: ${focused()}", focused()?.label?.startsWith(text("tdp_live")) == true)
        press(key)
        val f = focused()
        assertTrue("then: $f", f != null && f.clickable && f.whole && ringOn(f))
    }

    @Test fun fromALongPageThenA() = fromALongPage(KeyEvent.KEYCODE_BUTTON_A)

    @Test fun fromALongPageThenRight() = fromALongPage(KeyEvent.KEYCODE_DPAD_RIGHT)

    companion object {
        /** Three CPU clusters and a GPU, as the clock tables and the live reading are answered. */
        val HARDWARE = mapOf(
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
