package com.brumeh.pocketnuts.screens

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.shell.ShizukuShell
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

    @Test fun homeWithoutYtsuAsksForRoot() = device(false, setup = false) { assertTrue(tile(), text("tool_performance_no_root") in tile()) }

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

    companion object {
        private val NO_ROOT = DeviceInfo("AYANEO", "AYANEO", "Pocket Block", "Pocket_Block", "Pocket_Block", "MT8786", "12", 33, "test")
        private val MT6785 = DeviceInfo("ARBOR", "ARBOR", "GT78-VN", "GT78-VN", "GT78-VN", "MT6785V/CD", "12", 33, "BW03_test")

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun windows() = Screens.windows("BLOCK en 1.0,MICRO en 1.0")
    }
}
