package com.brumeh.pocketnuts.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.backup.OptimizationSettings
import com.brumeh.pocketnuts.backup.SettingsBackup
import com.brumeh.pocketnuts.backup.SettingsFile
import com.brumeh.pocketnuts.tdp.ChargeSettings
import com.brumeh.pocketnuts.tdp.ClockCaps
import com.brumeh.pocketnuts.tdp.OverlayMode
import com.brumeh.pocketnuts.tdp.OverlayPosition
import com.brumeh.pocketnuts.tdp.TdpSettings
import kotlinx.coroutines.runBlocking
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

/** Import asks before it replaces anything, once the file is picked and read. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportTest(private val size: Size, private val lang: String, private val scale: Float) {
    @get:Rule val rule = createEmptyComposeRule()
    @get:Rule val name = org.junit.rules.TestName()

    /** Every setting the app keeps, in memory and on disk. */
    private fun settings(app: PocketNutsApp): List<Any?> = listOf(app.tdp.settings.value, app.tdp.pcGames.value) +
        listOf("tdp", "opt_prefs", "opt_snapshots", "charge", "aya_mode_clocks", "volume_keys").map { app.getSharedPreferences(it, 0).all.toMap() }

    /** Home with settings of the user's own, the picker answered with [file], and what [settings] were before it. */
    private fun picked(file: String, stream: java.io.InputStream = file.byteInputStream(), test: Handheld.(PocketNutsApp, List<Any?>) -> Unit) =
        screen(rule, name, size, lang, scale, prefs = {
            it as PocketNutsApp
            FakeShell.answers = mapOf("SurfaceFlinger" to "Result: Parcel(00000000    '....')")
            runBlocking { it.tdp.importSettings(MINE, mapOf(GAME to "Mine")); it.shell.refresh(); assertTrue(it.optimizations.setSaturation(1.3f)) }
        }) {
            val app = activity.application as PocketNutsApp
            until("access is checked") { app.shell.status.value.checked }
            goTo(text("backup_title"))
            press(KeyEvent.KEYCODE_BUTTON_A)
            goTo(text("backup_import"))
            val before = settings(app)
            press(KeyEvent.KEYCODE_BUTTON_A)
            val uri = Uri.parse("content://t/settings.json")
            shadowOf(app.contentResolver).registerInputStream(uri, stream)
            shadowOf(activity).receiveResult(shadowOf(activity).nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(uri))
            resume()
            settle()
            test(app, before)
        }

    private fun Handheld.asks() = shows(text("backup_replace_ask"))

    private fun Handheld.onImport() {
        settle()
        val f = focused()
        assertTrue("on Import: $f", f != null && f.label == text("backup_import") && f.enabled && f.whole)
    }

    private fun Handheld.asked() {
        until("the question") { asks() }
        settle()
        assertEquals(text("cancel"), focused()?.label)
        listOf(text("cancel"), text("backup_replace")).forEach { b -> assertTrue("$b in view", page().any { it.label == b && it.whole }) }
        listOf("backup_replace_ask", "backup_replace_detail").forEach { q -> assertTrue("$q in view: ${texts()}", texts().any { (t, _, whole) -> t == text(q) && whole }) }
        assertTrue("the ring is drawn: ${focused()}", ringOn(focused()!!))
        frames(400)
    }

    @Test fun cancelChangesNothing() = picked(SAME) { app, before ->
        asked()
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(asks())
        onImport()
        assertEquals(before, settings(app))
    }

    @Test fun bChangesNothing() = picked(SAME) { app, before ->
        asked()
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertFalse(asks())
        onImport()
        assertEquals(before, settings(app))
    }

    @Test fun leavingThePageChangesNothing() = picked(SAME) { app, before ->
        asked()
        press(KeyEvent.KEYCODE_BUTTON_R1)
        press(KeyEvent.KEYCODE_BUTTON_L1)
        assertFalse("asked again", asks())
        assertEquals(before, settings(app))
    }

    /** A slow file, read to its end only after the page was left. */
    @Test fun aFileReadAfterLeavingAsksNothing() {
        val ready = java.util.concurrent.CountDownLatch(1)
        val read = java.util.concurrent.CountDownLatch(1)
        val slow = object : java.io.FilterInputStream(SAME.byteInputStream()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                ready.await(20, java.util.concurrent.TimeUnit.SECONDS)
                return super.read(b, off, len)
            }

            override fun close() {
                super.close()
                read.countDown()
            }
        }
        picked(SAME, slow) { app, before ->
            assertFalse(asks())
            press(KeyEvent.KEYCODE_BUTTON_R1)
            ready.countDown()
            assertTrue(read.await(5, java.util.concurrent.TimeUnit.SECONDS))
            settle()
            press(KeyEvent.KEYCODE_BUTTON_L1)
            goTo(text("backup_title"))
            if (!shows(text("backup_import"))) press(KeyEvent.KEYCODE_BUTTON_A)
            until("the card is free") { page().any { it.label == text("backup_import") && it.enabled } }
            assertFalse("asked by itself", asks())
            assertEquals(before, settings(app))
        }
    }

    @Test fun replacePutsTheFileInUse() = picked(SAME) { app, _ ->
        asked()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        if (focused()?.label != text("backup_replace")) press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(text("backup_replace"), focused()?.label)
        frames(400)
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the result") { shows(text("backup_imported")) }
        onImport()
        assertEquals(THEIRS, app.tdp.settings.value)
        assertEquals(.9f, app.optimizations.saturation)
        assertFalse(app.optimizations.reapplyAtBoot)
    }

    /** The clock limits in use stay, of the default and of the profile both have; the rest is the file's. */
    @Test fun anotherModelsFileKeepsTheClockLimits() = picked(OTHER) { app, _ ->
        asked()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        if (focused()?.label != text("backup_replace")) press(KeyEvent.KEYCODE_DPAD_DOWN)
        frames(400)
        press(KeyEvent.KEYCODE_BUTTON_A)
        until("the result") { shows(text("backup_imported_other")) }
        onImport()
        fun limits(from: ClockCaps, to: ClockCaps) = to.copy(cpu = from.cpu, gpuLevel = from.gpuLevel)
        val expected = THEIRS.copy(
            default = limits(MINE.default, THEIRS.default),
            games = mapOf(GAME to limits(MINE.games.getValue(GAME), THEIRS.games.getValue(GAME)), "com.their.game" to ClockCaps(autoFps = 40)),
        )
        assertEquals(expected, app.tdp.settings.value)
    }

    @Test fun aFileThatIsNotSettingsAsksNothing() = picked("{}") { app, before ->
        until("the error") { shows(text("backup_not_settings")) }
        assertFalse(asks())
        onImport()
        assertEquals(before, settings(app))
    }

    companion object {
        private const val GAME = "com.my.game"
        private val MINE = TdpSettings(
            enabled = true, default = ClockCaps(cpu = mapOf(0 to 1_500_000), gpuLevel = 1, watts = 8), games = mapOf(GAME to ClockCaps(cpu = mapOf(0 to 1_000_000), gpuLevel = 3), "com.mine.only" to ClockCaps(watts = 9)),
            overlay = OverlayMode.MINI, overlayLandscape = OverlayPosition(dx = .1f), overlayScale = 120, charge = ChargeSettings(enabled = true, limit = 70), chargerFree = true, record = true, fineVolume = 2, dsLiveScreen = true,
        )
        private val THEIRS = TdpSettings(
            default = ClockCaps(cpu = mapOf(0 to 700_000), gpuLevel = 6, autoFps = 60),
            games = mapOf(GAME to ClockCaps(cpu = mapOf(0 to 800_000), gpuLevel = 7, autoFps = 30), "com.their.game" to ClockCaps(cpu = mapOf(0 to 900_000), autoFps = 40)),
            overlayScale = 90,
        )

        private fun file(device: String) = SettingsBackup.encode(SettingsFile(device = device, performance = THEIRS, pcGames = mapOf(GAME to "Theirs"), optimizations = OptimizationSettings(saturation = .9f, reapplyAtBoot = false)))
        private val SAME = file(Handheld.DMG_INFO.device)
        private val OTHER = file("PocketX")

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1} {2}")
        fun windows() = Screens.windows("BLOCK en 1.0,BLOCK pt-rBR 1.3,BLOCK es 1.3,MICRO es 1.0,MICRO pt-rBR 1.3,MICRO es 1.3")
    }
}
