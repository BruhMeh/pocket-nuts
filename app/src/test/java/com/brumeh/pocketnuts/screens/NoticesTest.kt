package com.brumeh.pocketnuts.screens

import android.view.Display
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.optimize.PanelColor
import com.brumeh.pocketnuts.tdp.AutoTdp
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.LastAbove
import com.brumeh.pocketnuts.tdp.TdpRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.util.ReflectionHelpers

/**
 * Notices on the pages: the one for a game drawing far above its AutoTDP target (Performance), and the line under the
 * volume steps when Android turned their service off (Tweaks, on the one profile that has them).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoticesTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()
    @get:Rule val defects = DefectRule()

    // --- far above the AutoTDP target ---

    /**
     * A game that drew [fps] FPS on a [hz] Hz screen with a [target] FPS target, on a screen with [rates]; with
     * [profile] it has its own profile (that target set), else it runs on Default. The notice's state is the app's
     * own, put where the running service leaves it.
     */
    private fun above(rates: List<Int>, fps: Int = 120, target: Int = 60, hz: Int = 120, profile: Boolean, test: Handheld.() -> Unit) {
        // Portrait keeps one column, where a profile opens as a page of its own: these cases are for the two columns.
        assumeTrue("a landscape case", size.land)
        screen(rule, name, size, lang, scale, prefs = { app ->
            ShadowDisplayManager.setSupportedModes(Display.DEFAULT_DISPLAY, *rates.sortedDescending().mapIndexed { id, r -> mode(id, r) }.toTypedArray())
            shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
                packageName = GAME
                applicationInfo = android.content.pm.ApplicationInfo().also { it.packageName = GAME; it.nonLocalizedLabel = LABEL }
            })
            val tdp = (app as PocketNutsApp).tdp
            // The notice describes the caps in use: the game's own profile, or Default with that same target.
            if (profile) tdp.update { it.copy(games = mapOf(GAME to ClockCaps(autoFps = target))) }
            else tdp.update { it.copy(default = it.default.copy(autoFps = target)) }
            @Suppress("UNCHECKED_CAST")
            val runtime = ReflectionHelpers.getField<Any>(tdp, "_runtime") as MutableStateFlow<TdpRuntime>
            runtime.value = TdpRuntime(aboveTarget = LastAbove(LABEL, GAME, fps, target, hz, System.currentTimeMillis()))
        }, test = test)
    }

    /** A screen mode of [hz] Hz; the display is in mode 0, the fastest. Display.Mode's constructor is not in the public API. */
    private fun mode(id: Int, hz: Int): Display.Mode = ReflectionHelpers.callConstructor(
        Display.Mode::class.java,
        ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, id),
        ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, 1080),
        ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, 1920),
        ReflectionHelpers.ClassParameter.from(Float::class.javaPrimitiveType, hz.toFloat()),
    )

    /** The game's profile open in the pane beside the list. */
    private fun Handheld.gameProfile() {
        open(PERFORMANCE)
        goTo(LABEL)
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    /** Default open in the pane: the page starts on it. */
    private fun Handheld.defaultProfile() {
        open(PERFORMANCE)
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    private fun Handheld.notice() = text("tdp_above_target", 120, 60)

    /** Every text that was whole on screen at some step of the way down to the notice's buttons. */
    private val wholeSeen = HashSet<String>()

    private fun Handheld.lookForNotice() {
        texts().filter { it.third }.mapTo(wholeSeen) { it.first }
    }

    private fun Handheld.noticeSeen() = notice() in wholeSeen

    /**
     * Down from where the profile opened to the notice's [first] button, looking for its text whole on the way; it
     * lands on [first] or, side by side, on [other] when that one is nearer (the DS): then Left goes to [first].
     */
    private fun Handheld.downTo(first: String, other: String?) {
        lookForNotice()
        repeat(30) {
            val l = focused()?.label.orEmpty()
            if (l.contains(first) || (other != null && l.contains(other))) return@repeat
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            lookForNotice()
        }
        if (other != null && focused()?.label.orEmpty().contains(other)) press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("Down never reached \"$first\": ${focused()}", focused()?.label.orEmpty().contains(first))
        frames(400)
    }

    /** From the notice's first button to [second]: Right when they sit side by side, Down when stacked. */
    private fun Handheld.toSecond(second: String) {
        val f = focused()!!
        val s = page().firstOrNull { it.label.contains(second) } ?: error("no \"$second\" button: ${page()}")
        val beside = s.full.center.y in f.full.top..f.full.bottom
        press(if (beside) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_DOWN)
        lookForNotice()
        assertTrue("${if (beside) "Right" else "Down"} from the first button: ${focused()}", focused()?.label?.contains(second) == true)
        frames(400)
    }

    private fun Handheld.wholeNow(what: String) = assertTrue("$what is not whole while it has the focus: ${focused()}", focused()?.whole == true)

    private val rates = listOf(60, 90, 120)

    /** On the game's profile: the notice and both its buttons whole when the D-pad reaches them. */
    @Test fun aboveOnItsProfile() = above(rates, profile = true) {
        gameProfile()
        val (hz, target) = AutoTdp.aboveChoices(60, 120.0, rates, 120)
        assertTrue("no screen rate fits 60 to 78 Hz among $rates", hz != null)
        val screenButton = text("tdp_above_screen", hz!!)
        val targetButton = text("tdp_above_target_set", target)
        downTo(screenButton, targetButton)
        wholeNow(screenButton)
        toSecond(targetButton)
        wholeNow(targetButton)
        assertTrue("the notice's text was never whole on the way down to its buttons", noticeSeen())
    }

    /** A on "Screen at N Hz": the notice goes, the ring is on the refresh chip now set, whole on screen. */
    @Test fun aboveScreenButton() = above(rates, profile = true) {
        gameProfile()
        val (hz0, target) = AutoTdp.aboveChoices(60, 120.0, rates, 120)
        val hz = hz0!!
        downTo(text("tdp_above_screen", hz), text("tdp_above_target_set", target))
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("the notice stays after the screen's rate was set", !shows(notice()))
        val f = focused()
        assertTrue("after the press: $f", f != null && f.label.contains("$hz Hz") && f.whole)
        assertEquals(hz, (activity.application as PocketNutsApp).tdp.settings.value.games[GAME]?.refreshHz)
    }

    /** A on "Target N FPS": the notice goes, the ring is on the target chip now set, whole on screen. */
    @Test fun aboveTargetButton() = above(rates, profile = true) {
        gameProfile()
        val (hz, target) = AutoTdp.aboveChoices(60, 120.0, rates, 120)
        downTo(text("tdp_above_screen", hz!!), text("tdp_above_target_set", target))
        toSecond(text("tdp_above_target_set", target))
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("the notice stays after the target was set", !shows(notice()))
        val f = focused()
        assertTrue("after the press: $f", f != null && f.label.contains("$target FPS") && f.whole)
        assertEquals(target, (activity.application as PocketNutsApp).tdp.settings.value.games[GAME]?.autoFps)
    }

    /** On Default for a game without a profile: the "new profile" line, and A makes that game's profile and selects it. */
    @Test fun aboveOnDefault() = above(rates, profile = false) {
        defaultProfile()
        val newProfile = text("tdp_above_new_profile", LABEL)
        val (hz, target) = AutoTdp.aboveChoices(60, 120.0, rates, 120)
        downTo(text("tdp_above_screen", hz!!), text("tdp_above_target_set", target))
        toSecond(text("tdp_above_target_set", target))
        // On the Block at the larger font the longest text (six lines) and the new profile line fill the pane: its top is
        // read from the control above, the rest from the buttons.
        if (!(size == Size.BLOCK && scale > 1f && lang == "es")) assertTrue("the notice's text was never whole on the way down to its buttons", noticeSeen())
        assertTrue("the new profile line was never whole on the way down to the buttons", newProfile in wholeSeen)
        press(KeyEvent.KEYCODE_BUTTON_A)
        val made = (activity.application as PocketNutsApp).tdp.settings.value.games[GAME]
        assertEquals("the new profile's target", target, made?.autoFps)
        val f = focused()
        assertTrue("the new profile is not selected: $f", f != null && f.label.startsWith(LABEL) && f.whole)
    }

    /** No screen rate between the target and 1.3 times it: one button, and the line about capping the game. */
    @Test fun aboveNoRateFits() = above(listOf(120), profile = true) {
        gameProfile()
        val (hz, target) = AutoTdp.aboveChoices(60, 120.0, listOf(120), 120)
        assertEquals("a screen rate fits", null, hz)
        val targetButton = text("tdp_above_target_set", target)
        downTo(targetButton, null)
        wholeNow(targetButton)
        assertTrue("a screen button shows: ${page()}", page().none { it.label.startsWith(text("tdp_above_screen", 0).substringBefore("0")) })
        assertTrue("the notice's text was never whole on the way down to its button", noticeSeen())
        // The cap line sits under the button: whole now, or after one more Down.
        val cap = text("tdp_above_cap", 60)
        if (texts().none { it.first == cap && it.third }) press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("the cap line is not whole under the button", texts().any { it.first == cap && it.third })
    }

    // --- volume steps with their service off in Android ---

    /** The Pocket Advance with [steps] (0: off) and its volume service [listed] in Android's accessibility list or not. */
    private fun volume(steps: Int, listed: Boolean, test: Handheld.() -> Unit) {
        // The Pocket Advance's window is the MICRO shape, 640x427: the only one with volume steps.
        assumeTrue("the Pocket Advance's shape", size == Size.MICRO)
        screen(rule, name, size, lang, scale, info = Handheld.KPA_INFO, prefs = { app ->
            (app as PocketNutsApp).tdp.update { it.copy(fineVolume = steps) }
            listService(app, listed)
        }, test = test)
    }

    private fun listService(app: android.content.Context, on: Boolean) {
        val svc = "${app.packageName}/${com.brumeh.pocketnuts.tdp.VolumeKeyService::class.java.name}"
        android.provider.Settings.Secure.putString(app.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, if (on) svc else "")
    }

    private fun Handheld.serviceOff(steps: Int) = text("vol_service_off", text("vol_service_label"), 15 * steps)

    /**
     * Steps chosen, the service not listed: the line under the chips, whole once the D-pad is on the chip in use, or
     * at the larger font within the next presses of Down.
     */
    @Test fun volumeServiceOff() = volume(3, listed = false) {
        open(TWEAKS)
        goTo(text("vol_steps", 45))
        fun whole() = texts().any { it.first == serviceOff(3) && it.third }
        repeat(if (scale > 1f) 4 else 0) { if (!whole()) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertTrue("the line is never whole under the chips", whole())
    }

    /** The service listed again in Android (and the app back in front): the line goes. */
    @Test fun volumeServiceListedAgain() = volume(3, listed = false) {
        open(TWEAKS)
        assertTrue("no line while the service is off", shows(serviceOff(3)))
        listService(activity, true)
        resume()
        assertTrue("the line stays with the service listed", !shows(serviceOff(3)))
    }

    /** Steps off: no line, listed or not. */
    @Test fun volumeStepsOff() = volume(0, listed = false) {
        open(TWEAKS)
        val opening = raw("vol_service_off").substringBefore("%2\$d").replace("%1\$s", text("vol_service_label"))
        assertTrue("a line with the steps off", texts().none { it.first.startsWith(opening) })
    }

    // --- the display controls of a Pocket DMG, whose colors go through the vendor's display service ---

    /** Tweaks with inversion on; [route]: the DMG's own route (else SurfaceFlinger's), whose service answers [answer]. */
    private fun display(route: Boolean, answer: String = "panel=ok", test: Handheld.() -> Unit) {
        FakeShell.panel = answer
        FakeShell.display = "0\n2850\n0\n0\n0\n0\n1\n0"
        try {
            screen(rule, name, size, lang, scale, prefs = { app ->
                val repo = OptimizationRepository(app, (app as PocketNutsApp).shell, profileId = if (route) "pocket_dmg" else null)
                ReflectionHelpers.setField(app, "optimizations", repo)
            }) {
                open(TWEAKS)
                arrived()
                test()
            }
        } finally {
            FakeShell.panel = "panel=ok"
            FakeShell.display = ""
        }
    }

    /** Inversion does not replace the matrix on this route: no line says so. Elsewhere it does. */
    @Test fun inversionLineOnlyWhereItReplacesOurs() {
        display(route = true) {
            assertTrue("inversion is said to replace the values", !shows(text("warm_inversion")))
            assertEquals(3, page().count { it.slider && it.enabled })
            assertTrue("a reason with nothing wrong", !shows(text("disp_unknown_firmware")))
        }
    }

    @Test fun inversionLineStaysOnTheOldRoute() = display(route = false) { assertTrue(shows(text("warm_inversion"))) }

    /** Undo all, on another page, turns the matrix off; Tweaks, opened before, then shows stock. */
    @Test fun undoAllTurnsTheDisplayMatrixOff() = display(route = true) {
        val repo = (activity.application as PocketNutsApp).optimizations
        kotlinx.coroutines.runBlocking { repo.setSaturation(1.2f); repo.setWarm(true, 100) }
        press(KeyEvent.KEYCODE_BUTTON_L1, TWEAKS - OPTIMIZE)
        press(KeyEvent.KEYCODE_BUTTON_R1, TWEAKS - OPTIMIZE)
        assertTrue("the new values are not on the page", shows("1.20×"))
        press(KeyEvent.KEYCODE_BUTTON_L1, TWEAKS - OPTIMIZE)
        FakeShell.commands.clear()
        goTo(text("opt_undo_all"))
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the matrix is off") { !repo.ownsMatrix }
        settle()
        assertEquals(listOf(PanelColor().script()), FakeShell.commands.filter { "display.qservice" in it })
        press(KeyEvent.KEYCODE_BUTTON_R1, TWEAKS - OPTIMIZE)
        assertTrue("Tweaks still shows the old value", !shows("1.20×"))
    }

    /** Off this route Undo all has nothing to do with the display: a failure Tweaks shows stays there. */
    @Test fun undoAllLeavesTheOtherModelsFailureLine() = display(route = false) {
        for (route in listOf(false, true)) {
            val vm = com.brumeh.pocketnuts.optimize.OptimizeViewModel(activity.application)
            val state = ReflectionHelpers.getField<kotlinx.coroutines.flow.MutableStateFlow<com.brumeh.pocketnuts.optimize.OptimizeUiState>>(vm, "_state")
            state.value = state.value.copy(displayFailed = true, panelRoute = route)
            vm.applyAll(true)
            assertEquals(!route, state.value.displayFailed)
        }
    }

    /** The matrix did not turn off: the page says so beside Undo all, until the next try takes it. */
    @Test fun undoAllSaysWhenTheDisplayDidNotFollow() = display(route = true) {
        val repo = (activity.application as PocketNutsApp).optimizations
        kotlinx.coroutines.runBlocking { repo.setSaturation(1.2f) }
        press(KeyEvent.KEYCODE_BUTTON_L1, TWEAKS - OPTIMIZE)
        goTo(text("opt_undo_all"))
        FakeShell.panel = "panel=failed"
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the failure is on screen") { texts().any { it.first == text("disp_failed") && it.third } }
        FakeShell.panel = "panel=ok"
        settle()
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the matrix is off") { !repo.ownsMatrix }
        settle()
        assertTrue("the failure stays after it worked", !shows(text("disp_failed")))
    }

    /** The Tweaks sliders with a panel that takes [WRITE] ms per write; returns with everything written. */
    private fun sliders(test: Handheld.(OptimizationRepository, MutableList<String>) -> Unit) = display(route = true) {
        val running = java.util.concurrent.atomic.AtomicInteger()
        val written = java.util.concurrent.CopyOnWriteArrayList<String>()
        FakeShell.onPanel = {
            assertEquals("writes at once", 1, running.incrementAndGet())
            kotlinx.coroutines.delay(WRITE)
            running.decrementAndGet()
            written += it
            "panel=ok"
        }
        try { test((activity.application as PocketNutsApp).optimizations, written) } finally { FakeShell.onPanel = null }
    }

    /** [n] presses [ms] apart; every one shows at once, whatever the panel is doing. */
    private fun Handheld.quick(code: Int, n: Int, ms: Long = 100, shown: (Int) -> String) = repeat(n) { i ->
        tap(code)
        val end = System.nanoTime() + ms * 1_000_000
        do { frame(); Thread.sleep(2); assertTrue("press ${i + 1}: no ${shown(i + 1)} in ${texts().map { it.first }}", i == 0 || shows(shown(i + 1))) } while (System.nanoTime() < end)
    }

    /** Down to the first slider, the saturation: 0.05 a step from 0.50 to 1.50. */
    private fun Handheld.saturationSlider() {
        repeat(20) { if (focused()?.slider == true) return; press(KeyEvent.KEYCODE_DPAD_DOWN) }
        error("not on the saturation: ${focused()}")
    }

    private fun x(v: Int) = "%.2f\u00d7".format(v / 100f)

    /** Quick presses, then a held key, then right and left: no step is lost, few writes, the last value is the one saved. */
    @Test fun quickPressesOnASliderAllCount() = sliders { repo, written ->
        saturationSlider()
        fun ends(v: Int) {
            val start = System.nanoTime()
            until("${x(v)} is saved") { repo.saturation == v / 100f }
            assertTrue("too slow", System.nanoTime() - start < 1_500_000_000)
            settle()
            assertTrue("not ${x(v)} on the page", shows(x(v)))
            assertEquals(PanelColor(saturation = v / 100f).script(), written.last())
        }
        quick(KeyEvent.KEYCODE_DPAD_LEFT, 10) { x(100 - 5 * it) }
        ends(50)
        assertTrue("${written.size} writes", written.size < 9)
        quick(KeyEvent.KEYCODE_DPAD_RIGHT, 20, ms = 50) { x(50 + 5 * it) }
        ends(150)
        quick(KeyEvent.KEYCODE_DPAD_RIGHT, 3) { x(150) }
        quick(KeyEvent.KEYCODE_DPAD_LEFT, 5) { x(150 - 5 * it) }
        ends(125)
    }

    /** The last of them fails: what is saved shows again, with the line that says so. */
    @Test fun aFailedLastWriteShowsWhatIsSaved() = sliders { repo, _ ->
        saturationSlider()
        quick(KeyEvent.KEYCODE_DPAD_LEFT, 1) { x(95) }
        until("the first is saved") { repo.saturation == .95f }
        FakeShell.onPanel = { kotlinx.coroutines.delay(WRITE); "panel=failed" }
        quick(KeyEvent.KEYCODE_DPAD_LEFT, 4) { x(95 - 5 * it) }
        until("the saved value is back") { shows(x(95)) }
        settle()
        assertEquals(.95f, repo.saturation)
        val vm = androidx.lifecycle.ViewModelProvider(activity)[com.brumeh.pocketnuts.optimize.FixesViewModel::class.java]
        assertTrue("no failure line", vm.state.value.displayFailed)
    }

    /** Undo all from any page: Tweaks, open, shows stock without being opened again. */
    @Test fun undoAllShowsAtOnceOnAnOpenTweaks() = display(route = true) {
        val app = activity.application
        val repo = (app as PocketNutsApp).optimizations
        kotlinx.coroutines.runBlocking { repo.setSaturation(1.2f); repo.setContrast(.9f) }
        resume()
        assertTrue("the values are not on the page", shows("0.90\u00d7") && shows("1.20\u00d7"))
        val vm = com.brumeh.pocketnuts.optimize.FixesViewModel(app)
        assertEquals(.9f, vm.state.value.contrast)
        vm.applyAll(false)
        until("the matrix is off") { !repo.ownsMatrix }
        settle()
        assertEquals(1f to 1f, vm.state.value.contrast to vm.state.value.saturation)
        assertTrue("the old values stay", !shows("0.90\u00d7") && !shows("1.20\u00d7"))
    }

    /** A display service the app does not know: the reason, and every control off. */
    @Test fun unknownDisplayServiceTurnsTheControlsOff() = display(route = true) {
        // Read again once the page is there: with nothing to use, a page that opens so may focus nothing until a key.
        goTo(text("refresh"))
        FakeShell.panel = "panel=unknown"
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the controls are blocked") { shows(text("disp_unknown_firmware")) }
        settle()
        assertTrue("no reason on screen", shows(text("disp_unknown_firmware")))
        assertTrue("root is not what is missing", !shows(text("warm_needs_root")))
        assertTrue("a control still on: ${page()}", page().none { it.enabled && (it.slider || it.label.startsWith(text("warm_title"))) })
    }

    companion object {
        const val GAME = "org.ppsspp.ppsspp"
        const val LABEL = "PPSSPP"
        const val WRITE = 250L

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} x{2}")
        fun windows() = Screens.windows("DMG en 1.0,BLOCK en 1.0,MICRO en 1.0")
    }
}
