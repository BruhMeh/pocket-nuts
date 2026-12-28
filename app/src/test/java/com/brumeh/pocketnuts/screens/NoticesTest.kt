package com.brumeh.pocketnuts.screens

import android.view.Display
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.PocketNutsApp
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
            ShadowDisplayManager.setSupportedModes(Display.DEFAULT_DISPLAY, *rates.map { mode(it) }.toTypedArray())
            shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
                packageName = GAME
                applicationInfo = android.content.pm.ApplicationInfo().also { it.packageName = GAME; it.nonLocalizedLabel = LABEL }
            })
            val tdp = (app as PocketNutsApp).tdp
            if (profile) tdp.update { it.copy(games = mapOf(GAME to ClockCaps(autoFps = target))) }
            @Suppress("UNCHECKED_CAST")
            val runtime = ReflectionHelpers.getField<Any>(tdp, "_runtime") as MutableStateFlow<TdpRuntime>
            runtime.value = TdpRuntime(aboveTarget = LastAbove(LABEL, GAME, fps, target, hz, System.currentTimeMillis()))
        }, test = test)
    }

    /** A screen mode of [hz] Hz; Display.Mode's constructor is not in the public API. */
    private fun mode(hz: Int): Display.Mode = ReflectionHelpers.callConstructor(
        Display.Mode::class.java,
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

    /** The notice's text whole on screen. */
    private fun Handheld.noticeWhole() =
        assertTrue("the notice is not whole: ${texts().firstOrNull { it.first == notice() }}", texts().any { it.first == notice() && it.third })

    /** Each of [buttons], reached by the D-pad, is whole while it has the focus. */
    private fun Handheld.buttonsWhole(buttons: List<String>) {
        for (b in buttons) {
            goTo(b)
            assertTrue("$b is not whole: ${focused()}", focused()?.whole == true)
        }
    }

    private val rates = listOf(60, 90, 120)

    /** On the game's profile: the notice and both its buttons whole when the D-pad reaches them. */
    @Test fun aboveOnItsProfile() = above(rates, profile = true) {
        gameProfile()
        val (hz, target) = AutoTdp.aboveChoices(60, 120.0, rates, 120)
        assertTrue("no screen rate fits 60 to 78 Hz among $rates", hz != null)
        noticeWhole()
        buttonsWhole(listOf(text("tdp_above_screen", hz!!), text("tdp_above_target_set", target)))
    }

    /** A on "Screen at N Hz": the notice goes, the ring is on the refresh chip now set, whole on screen. */
    @Test fun aboveScreenButton() = above(rates, profile = true) {
        gameProfile()
        val hz = AutoTdp.aboveChoices(60, 120.0, rates, 120).first!!
        goTo(text("tdp_above_screen", hz))
        slowA()
        assertTrue("the notice stays after the screen's rate was set", !shows(notice()))
        val f = focused()
        assertTrue("after the press: $f", f != null && f.label.contains("$hz Hz") && f.whole)
        assertEquals(hz, (activity.application as PocketNutsApp).tdp.settings.value.games[GAME]?.refreshHz)
    }

    /** A on "Target N FPS": the notice goes, the ring is on the target chip now set, whole on screen. */
    @Test fun aboveTargetButton() = above(rates, profile = true) {
        gameProfile()
        val target = AutoTdp.aboveChoices(60, 120.0, rates, 120).second
        goTo(text("tdp_above_target_set", target))
        slowA()
        assertTrue("the notice stays after the target was set", !shows(notice()))
        val f = focused()
        assertTrue("after the press: $f", f != null && f.label.contains("$target FPS") && f.whole)
        assertEquals(target, (activity.application as PocketNutsApp).tdp.settings.value.games[GAME]?.autoFps)
    }

    /** On Default for a game without a profile: the "new profile" line, and A makes that game's profile and selects it. */
    @Test fun aboveOnDefault() = above(rates, profile = false) {
        defaultProfile()
        val newProfile = text("tdp_above_new_profile", LABEL)
        assertTrue("the new profile line is not whole", texts().any { it.first == newProfile && it.third })
        noticeWhole()
        val target = AutoTdp.aboveChoices(60, 120.0, rates, 120).second
        goTo(text("tdp_above_target_set", target))
        slowA()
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
        noticeWhole()
        assertTrue("a screen button shows: ${page()}", page().none { it.label.startsWith(text("tdp_above_screen", 0).substringBefore("0")) })
        buttonsWhole(listOf(text("tdp_above_target_set", target)))
        val cap = text("tdp_above_cap", 60)
        assertTrue("the cap line is not whole", texts().any { it.first == cap && it.third })
    }

    /** A, once the app takes it again: it takes no A for 350 ms after it placed the focus (TOO_SOON_MS). */
    private fun Handheld.slowA() {
        frames(400)
        press(KeyEvent.KEYCODE_BUTTON_A)
    }

    // --- volume steps with their service off in Android ---

    /** The Pocket Advance with [steps] (0: off) and its volume service [listed] in Android's accessibility list or not. */
    private fun volume(steps: Int, listed: Boolean, test: Handheld.() -> Unit) {
        assumeTrue("a landscape case", size.land)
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

    /** Steps chosen, the service not listed: the line under the chips, whole once the D-pad is on the chip in use. */
    @Test fun volumeServiceOff() = volume(3, listed = false) {
        open(TWEAKS)
        goTo(text("vol_steps", 45))
        assertTrue("the line is not whole under the chips", texts().any { it.first == serviceOff(3) && it.third })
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

    companion object {
        const val GAME = "org.ppsspp.ppsspp"
        const val LABEL = "PPSSPP"

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} x{2}")
        fun windows() = Screens.windows("DMG en 1.0,BLOCK en 1.0")
    }
}
