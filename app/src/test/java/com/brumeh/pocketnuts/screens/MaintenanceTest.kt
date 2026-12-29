package com.brumeh.pocketnuts.screens

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.optimize.MaintenanceAction
import com.brumeh.pocketnuts.optimize.OptimizationCatalog
import com.brumeh.pocketnuts.optimize.Requirement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A maintenance action's result: under its own row, in view with its Run button, which has the ring again. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaintenanceTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    private fun Handheld.runButtons() = page().filter { it.label == text("maint_run") }.sortedBy { it.full.top }

    /** Runs the [row]th action ([title]) and checks its result, which ends with [says]. */
    private fun result(row: Int, title: String, fails: String? = null, answers: Map<String, String> = emptyMap(), says: Handheld.() -> String) =
        screen(rule, name, size, lang, scale, prefs = { FakeShell.answers = answers }) {
            FakeShell.fails = fails
            open(OPTIMIZE)
            press(KeyEvent.KEYCODE_DPAD_DOWN, 40)
            repeat(12) { if (runButtons().getOrNull(row)?.focused != true) press(KeyEvent.KEYCODE_DPAD_UP) }
            assertTrue("on Run: ${focused()}", runButtons()[row].focused)
            frames(400)
            FakeShell.takes = 50
            press(KeyEvent.KEYCODE_BUTTON_A)
            if (shows(text("maint_caches_ask"))) {
                press(KeyEvent.KEYCODE_DPAD_RIGHT)
                if (focused()?.label != text("maint_caches_action")) press(KeyEvent.KEYCODE_DPAD_DOWN)
                frames(400)
                press(KeyEvent.KEYCODE_BUTTON_A)
            }
            val line = text(title) + ": " + says()
            until("the result") { shows(line) }
            settle()
            val f = focused()
            assertTrue("the ring: $f", f != null && f.whole && runButtons()[row].focused)
            val shown = texts().first { it.first == line }
            assertTrue("in view: $shown", shown.third && shown.second.top > f!!.full.top)
        }

    @Test fun trimDone() = result(1, "maint_fstrim_title") { text("maint_done") }

    @Test fun trimFailed() = result(1, "maint_fstrim_title", fails = "sm fstrim") { text("result_failures", 0, 1) }

    @Test fun cachesDone() = result(2, "maint_caches_title") { text("maint_done") }

    /** Every app fails: ten of them under the row. */
    @Test fun compileFailed() = result(0, "maint_compile_title", answers = mapOf("pm list packages -e" to (1..20).joinToString("\n") { "package:com.app.n$it" })) { text("result_failures", 0, 20) }

    @Test fun compileDone() = result(0, "maint_compile_title", answers = apps(20) + ("cmd package compile" to "Success")) { text("result_ok", 20) }

    private fun apps(n: Int) = mapOf("pm list packages -e" to (1..n).joinToString("\n") { "package:com.app.n$it" })

    /** Cancelled a few seconds into [row]'s action, as on a device: the ring is on its Run button, all of it on screen, and stays there. */
    private fun cancelled(row: Int) = screen(rule, name, size, lang, scale, prefs = { FakeShell.answers = apps(77) }) {
        open(OPTIMIZE)
        press(KeyEvent.KEYCODE_DPAD_DOWN, 40)
        repeat(12) { if (runButtons().getOrNull(row)?.focused != true) press(KeyEvent.KEYCODE_DPAD_UP) }
        frames(400)
        FakeShell.takes = if (row == 0) 100 else 60_000
        press(KeyEvent.KEYCODE_BUTTON_A)
        frames(1_500)
        FakeShell.takes = 60_000
        frames(1_500)
        assertTrue("on Cancel: ${focused()}", focused()?.run { label == text("cancel") && whole } == true)
        press(KeyEvent.KEYCODE_BUTTON_A)
        frames(2_000)
        val f = focused()
        assertTrue("the ring: $f", f != null && f.whole && ringOn(f) && runButtons()[row].focused)
    }

    @Test fun compileCancelled() = cancelled(0)

    @Test fun trimCancelled() = cancelled(1)

    /** What the device answers for the optimizations when it has no root: those that need it are not listed. */
    private fun noRootItems() = OptimizationCatalog.items.flatMap { item -> item.tweaks.map { item.requirement } }
        .mapIndexed { i, needs -> if (needs == Requirement.ROOT || needs == Requirement.CGROUP_FREEZER) "$i|__ABSENT__" else "$i|" }.joinToString("\n")

    /**
     * The first run on a page just opened: the ring is on Cancel, all of it on screen, and then on
     * Run again. The control Android focuses in between is its card's first one, whose title is then scrolled in too.
     */
    private fun firstRun(row: Int) = screen(rule, name, size, lang, scale, prefs = { FakeShell.answers = apps(77) + ("cgroup.freeze" to noRootItems()) }) {
        open(OPTIMIZE)
        // To Trim, then up for Compile: the last optimization is at the page's top edge in both.
        repeat(40) { if (runButtons().getOrNull(1)?.focused != true) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        if (row == 0) press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("on Run: ${focused()}", runButtons()[row].focused)
        frames(400)
        FakeShell.takes = if (row == 0) 100 else 60_000
        press(KeyEvent.KEYCODE_BUTTON_A)
        frames(2_000)
        val c = focused()
        assertTrue("on Cancel: $c", c != null && c.label == text("cancel") && c.whole && ringOn(c))
        press(KeyEvent.KEYCODE_BUTTON_A)
        frames(2_000)
        val f = focused()
        assertTrue("the ring: $f", f != null && f.whole && ringOn(f) && runButtons()[row].focused)
    }

    @Test fun compileFirstRun() = firstRun(0)

    @Test fun trimFirstRun() = firstRun(1)

    /** Cancelled is not failed, the ring is back on Run, and what is started right after is left alone. */
    @Test fun cancelSaysNothingAndLeavesTheNextOneAlone() = screen(rule, name, size, lang, scale) {
        open(OPTIMIZE)
        press(KeyEvent.KEYCODE_DPAD_DOWN, 40)
        repeat(12) { if (runButtons().getOrNull(1)?.focused != true) press(KeyEvent.KEYCODE_DPAD_UP) }
        frames(400)
        FakeShell.takes = 60_000
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(text("cancel"), focused()?.label)
        frames(400)
        press(KeyEvent.KEYCODE_BUTTON_A)
        settle()
        assertTrue("on Run: ${focused()}", runButtons()[1].focused)
        assertFalse("${texts()}", texts().any { (t, _, _) -> t.startsWith(text("maint_fstrim_title") + ":") })
        val vm = androidx.lifecycle.ViewModelProvider(activity)[com.brumeh.pocketnuts.optimize.OptimizeViewModel::class.java]
        vm.runMaintenance(MaintenanceAction.FSTRIM)
        frames(200)
        vm.cancelMaintenance()
        vm.runMaintenance(MaintenanceAction.COMPILE_SPEED)
        settle()
        assertEquals(MaintenanceAction.COMPILE_SPEED, vm.state.value.maintenanceRunning)
        assertTrue("${page()}", page().any { it.label == text("cancel") })
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun windows() = Screens.windows("BLOCK en 1.0,BLOCK pt-rBR 1.3,MICRO es 1.0,MICRO en 1.0")
    }
}
