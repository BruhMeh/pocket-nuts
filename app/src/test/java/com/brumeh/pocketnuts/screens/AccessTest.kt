package com.brumeh.pocketnuts.screens

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.shell.ShizukuSetupState
import com.brumeh.pocketnuts.shell.ShizukuShell
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers
import rikka.shizuku.Shizuku

/** Shizuku's server, running and allowed or not there. Nothing it is asked to run starts. */
@Implements(Shizuku::class)
class FakeShizuku {
    companion object {
        var up = false
        @JvmStatic @Implementation fun pingBinder(): Boolean = up
        @JvmStatic @Implementation fun checkSelfPermission(): Int = PackageManager.PERMISSION_GRANTED
        @JvmStatic @Implementation fun getUid(): Int = 2000
    }
}

/** What the app says about access on a model without root for apps, with and without the firmware's `ytsu`. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class, FakeShizuku::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell", "rikka.shizuku"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()
    @get:Rule val dir = org.junit.rules.TemporaryFolder()

    @After fun down() { FakeShizuku.up = false }

    private fun ytsu(shell: ShizukuShell, there: Boolean) =
        ReflectionHelpers.setField(shell, "ytsu", if (there) dir.newFile() else java.io.File(dir.root, "none"))

    private fun device(ytsu: Boolean, setup: Boolean, before: (PocketNutsApp) -> Unit = {}, info: DeviceInfo = NO_ROOT, test: Handheld.() -> Unit) = screen(rule, name, size, lang, scale, info = info, prefs = {
        FakeShell.on = false
        ytsu((it as PocketNutsApp).shell.shizuku, ytsu)
        before(it)
        if (setup) it.getSharedPreferences("ui", 0).edit().putBoolean("onboarded", false).putInt("onboarding_step", 1).commit()
    }) {
        until("access is checked") { (activity.application as PocketNutsApp).shell.status.value.checked }
        settle()
        test()
    }

    private fun Handheld.card() = shows(text("ob_rootsz_title"))

    /** What Home's Performance tile says under its name. */
    private fun Handheld.tile() = page().first { it.label.startsWith(text("tool_performance") + " ") }.label

    private fun setup(there: Boolean) = device(there, setup = true) {
        // The steps to Shizuku are there either way.
        assertTrue(shows(text("ob_access_title")) && shows(text("ob_s1_do")))
        assertEquals(!there, card())
    }

    @Test fun setupWithYtsuOffersNoRootScript() = setup(true)

    @Test fun setupWithoutYtsuOffersIt() = setup(false)

    /** The MT6785 firmwares call themselves ARBOR; there the root script's Shizuku is killed as it starts. */
    @Test fun setupOffersNoRootScriptWhereItCannotWork() =
        device(false, setup = true, info = MT6785) { assertFalse(card()) }

    /** Their CPU limits go through AYANEO's mode file: Shizuku is enough. */
    @Test fun homeAsksForAccessOnlyWhereTheModeFileSetsTheClocks() =
        device(false, setup = false, info = MT6785) { assertTrue(tile(), text("hero_access_none") in tile()) }

    @Test fun homeWithYtsuAsksForAccessOnly() = device(true, setup = false) { assertTrue(tile(), text("hero_access_none") in tile()) }

    /** Without any access every closed section says that, once each, and nothing offers the way to them. */
    @Test fun homeWithoutAccessSaysItOnEveryClosedTile() = device(false, setup = false) {
        val none = text("hero_access_none")
        for (tool in listOf("tool_optimize", "tool_performance", "tool_battery", "tool_device")) {
            val t = page().first { it.label.startsWith(text(tool) + " ") }
            assertTrue("$t", none in t.label && !t.enabled)
        }
        assertTrue("no L1/R1: ${texts()}", shows(text("hint_bar_setup_back")) && !shows(text("hint_bar")))
        fun said() = texts().count { (t, r, _) -> t == none && r.left < 204 * density() }
        val closed = said()
        press(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("in the side menu: ${focused()}", focused()?.rail == true)
        assertEquals("the side menu says it once", closed + 1, said())
    }

    /** While access is still being checked no tile says it is missing. */
    @Test fun homeSaysNothingBeforeTheCheck() = device(false, setup = false) {
        val vm = androidx.lifecycle.ViewModelProvider(activity)[com.brumeh.pocketnuts.ui.HomeViewModel::class.java]
        val state = ReflectionHelpers.getField<MutableStateFlow<com.brumeh.pocketnuts.ui.HomeState>>(vm, "_state")
        assertTrue(text("hero_access_none") in tile())
        state.value = state.value.copy(backends = com.brumeh.pocketnuts.shell.BackendsStatus())
        frames(100)
        val none = page().filter { text("hero_access_none") in it.label || text("tool_performance_no_root") in it.label }
        assertTrue("$none", none.isEmpty() && page().any { it.label.startsWith(text("tool_performance") + " ") })
    }

    private fun shizuku(app: PocketNutsApp) {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = ShizukuShell.SHIZUKU_PACKAGE })
        FakeShizuku.up = true
    }

    /** ytsu's try got no answer in time: Shizuku works, without root, and nothing is known about ytsu. */
    @Test fun homeWithShizukuAndNoAnswerFromYtsuAsksForRoot() = device(true, setup = false, before = {
        shizuku(it)
        ReflectionHelpers.setField(it.shell.shizuku, "ytsuRoot", false)
    }) {
        val b = (activity.application as PocketNutsApp).shell.status.value
        assertTrue("$b", b.hasShell && !b.hasRoot && b.ytsu)
        assertTrue(tile(), text("tool_performance_no_root") in tile())
    }

    /** Shizuku runs, and the firmware's ytsu answers nothing. */
    private fun failed(app: PocketNutsApp) {
        shizuku(app)
        val s = runBlocking { app.shell.refresh() }
        assertTrue("$s", s.hasShell && !s.hasRoot && !s.ytsu)
    }

    @Test fun homeWithAYtsuThatFailsAsksForRoot() = device(true, setup = false, before = ::failed) { assertTrue(tile(), text("tool_performance_no_root") in tile()) }

    /** The root script is offered again, also with Shizuku stopped and the app started anew: that is when setup shows it. */
    @Test fun setupWithAYtsuThatFailsOffersTheRootScript() = device(true, setup = true, before = { failed(it); FakeShizuku.up = false }) {
        assertTrue(card())
        assertFalse(ShizukuShell(activity.applicationContext).also { ytsu(it, true) }.rootsByYtsu)
    }

    /**
     * Install Shizuku keeps the ring while it works, with its progress in view, and has it when the work ends: after a
     * failure, with Android's own dialog over the app, and back from it. Once installed, the next step's button has it.
     */
    private fun install(setup: Boolean, button: String, next: String) = device(false, setup = setup) {
        val app = activity.application as PocketNutsApp
        val state = ReflectionHelpers.getField<MutableStateFlow<ShizukuSetupState>>(app.shizukuInstaller, "_state")
        fun on(what: String, label: String, progress: String? = null) {
            settle()
            val f = focused()
            assertTrue("$what: $f", f != null && f.label == text(label) && f.whole)
            // The bar lies above the button: 16 dp of gap and 4 dp of its own.
            if (progress != null) assertTrue("$what, progress in view: ${texts()}", f!!.full.top > 24 * density() && texts().any { (t, _, whole) -> whole && t == progress })
        }
        goTo(text(button))
        state.value = ShizukuSetupState.Downloading(null)
        on("download", button)
        state.value = ShizukuSetupState.Downloading(.5f)
        on("half", button)
        tap(android.view.KeyEvent.KEYCODE_BUTTON_A)
        assertEquals("a press while it works does nothing", ShizukuSetupState.Downloading(.5f), state.value)
        state.value = ShizukuSetupState.Failed("no", offline = true)
        on("failed", button, text("ob_s1_offline"))
        state.value = ShizukuSetupState.Downloading(.9f)
        on("again", button)
        state.value = ShizukuSetupState.Installing
        on("installing", button, text("shizuku_installing"))
        state.value = ShizukuSetupState.WaitingForUser
        on("dialog opens", button, text("shizuku_waiting_user"))
        // Android's dialog covers the app, then closes: refused first, accepted the second time.
        resume()
        state.value = ShizukuSetupState.Idle
        on("refused", button)
        state.value = ShizukuSetupState.WaitingForUser
        shizuku(app)
        FakeShizuku.up = false
        state.value = ShizukuSetupState.Idle
        app.shell.shizuku.refreshState()
        resume()
        until("the next step") { shows(text(next)) }
        settle()
        assertTrue("installed: ${focused()}", focused()?.label == text(next) && focused()!!.whole)
    }

    @Test fun setupInstallKeepsTheRing() = install(true, "ob_s1_do", "ob_s2_do")

    @Test fun homeInstallKeepsTheRing() = install(false, "shizuku_install", "shizuku_open")

    /** Shizuku only has to be started: the button for that has the first focus, whole; once it runs, a control of the page has the ring. */
    private fun stopped(allowed: Boolean, button: String) = device(false, setup = false, before = {
        shizuku(it)
        FakeShizuku.up = false
        if (allowed) shadowOf(it).grantPermissions(android.Manifest.permission.WRITE_SECURE_SETTINGS)
    }) {
        val f = focused()
        assertTrue("first: $f", f != null && f.label == text(button) && f.whole)
        assertTrue("the ring is drawn: $f", ringOn(f!!))
        FakeShizuku.up = true
        resume()
        until("access") { (activity.application as PocketNutsApp).shell.status.value.hasShell }
        settle()
        val after = focused()
        assertTrue("started: $after", after != null && !after.rail && after.whole && after.label.startsWith(text("tool_debloat")))
    }

    @Test fun homeStoppedStartsOnOpenShizuku() = stopped(false, "shizuku_open")

    @Test fun homeStoppedStartsOnWirelessDebugging() = stopped(true, "reboot_start")

    /** The setup's last page: the note beside the button wraps, the button keeps its one line. */
    @Test fun setupsLastButtonKeepsItsLine() = screen(rule, name, size, "pt-rBR", 1.3f, prefs = {
        it.getSharedPreferences("ui", 0).edit().putBoolean("onboarded", false).putInt("onboarding_step", 2).commit()
    }) {
        settle()
        val button = page().first { it.label == text("ob_home") }
        val note = texts().first { (t, _, _) -> t == text("ob_later") }
        val px = density()
        assertTrue("one line: $button", button.full.height < 60 * px)
        assertTrue("16 dp apart: $note, $button", button.full.left - note.second.right >= 15 * px)
    }

    companion object {
        private val NO_ROOT = DeviceInfo("AYANEO", "AYANEO", "Pocket Block", "Pocket_Block", "Pocket_Block", "MT8786", "12", 33, "test")
        private val MT6785 = DeviceInfo("ARBOR", "ARBOR", "GT78-VN", "GT78-VN", "GT78-VN", "MT6785V/CD", "12", 33, "BW03_test")

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun windows() = Screens.windows("BLOCK en 1.0,MICRO en 1.0")
    }
}
