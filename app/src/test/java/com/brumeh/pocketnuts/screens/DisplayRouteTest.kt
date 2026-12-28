package com.brumeh.pocketnuts.screens

import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceCatalog
import com.brumeh.pocketnuts.optimize.DisplayState
import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.optimize.PanelColor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the display controls send, per model, through the real repository. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
class DisplayRouteTest {
    private val app get() = RuntimeEnvironment.getApplication() as PocketNutsApp

    private fun repo(id: String?): OptimizationRepository {
        app.getSharedPreferences("opt_prefs", 0).edit().clear().commit()
        FakeShell.on = true
        FakeShell.panel = "panel=ok"
        FakeShell.commands.clear()
        return OptimizationRepository(app, app.shell, profileId = id)
    }

    private fun sent() = FakeShell.commands.filter { it != "id -u" }.also { FakeShell.commands.clear() }

    /** Every way the display values are written: sliders, the job, app start, boot, a settings file. */
    private fun everyPath(r: OptimizationRepository): List<String> = runBlocking {
        r.setSaturation(1.2f); r.setBlackLevel(.05f); r.setContrast(1.04f); r.setWarm(true, 100)
        r.reapplyColorMatrix()
        r.restoreMatrixOnStart()
        r.reapplyOncePerBoot()
        r.importSettings(emptySet(), .8f, .02f, .95f, true, false, 50)
        r.setSaturation(1f); r.setBlackLevel(0f); r.setContrast(1f)
        r.reapplyColorMatrix()
        sent()
    }

    @Test fun everyOtherModelSendsTheSameCommands() {
        val others = DeviceCatalog.parse(app.assets.open("devices/devices.json").bufferedReader().readText()).profiles.map { it.id }.filter { it != "pocket_dmg" } + null
        assertTrue(others.size > 15)
        for (id in others) assertEquals("$id", BEFORE, everyPath(repo(id)))
    }

    @Test fun undoAllReachesTheDisplayControlsOnlyOnThisRoute() = runBlocking {
        for ((id, left) in listOf(null to 1.04f, "pocket_dmg" to 1f)) {
            val r = repo(id)
            r.setContrast(1.04f)
            sent()
            assertTrue(r.panelToStock())
            assertEquals(left, r.contrast)
            assertEquals(if (id == null) emptyList() else listOf(PanelColor().script()), sent())
        }
    }

    @Test fun thePocketDmgSendsOneMatrixAndNothingToSurfaceFlinger() = runBlocking {
        val r = repo("pocket_dmg")
        assertTrue(r.setSaturation(1.2f) && r.setBlackLevel(.05f) && r.setContrast(1.04f) && r.setWarm(true, 100))
        val all = PanelColor(1.2f, .05f, 1.04f, warm = true, warmIntensity = 100)
        assertEquals(
            listOf(all.copy(blackLevel = 0f, contrast = 1f, warm = false), all.copy(contrast = 1f, warm = false), all.copy(warm = false), all).map { it.script() },
            sent(),
        )
        // The job, app start and boot put all four back in one write; inversion and correction are not asked about.
        r.reapplyColorMatrix(); r.restoreMatrixOnStart(); r.reapplyOncePerBoot()
        assertEquals(List(3) { all.script() }, sent())
        // Saturation alone comes back too, after a boot and after the app was killed.
        r.setBlackLevel(0f); r.setContrast(1f); r.setWarm(false, 100)
        assertTrue(r.ownsMatrix && r.hasBootWork)
        sent()
        // The last one back at stock turns the matrix off.
        r.setSaturation(1f)
        assertEquals(listOf(PanelColor().script()), sent())
        r.reapplyColorMatrix(); r.restoreMatrixOnStart()
        assertEquals(emptyList<String>(), sent())
    }

    @Test fun anUnknownServiceBlocksTheControlsAndKeepsTheValues() = runBlocking {
        for (answer in listOf("panel=unknown", "panel=wrong")) {
            val r = repo("pocket_dmg")
            assertTrue(r.setContrast(1.04f))
            FakeShell.panel = answer
            assertEquals(false, r.setBlackLevel(.05f))
            assertTrue(r.panelBlocked.value)
            assertEquals(1.04f to 0f, r.contrast to r.blackLevel)
            sent()
            // Nothing more is written while the app lives.
            assertEquals(false, r.setSaturation(1.2f))
            r.reapplyColorMatrix(); r.checkPanel()
            assertEquals(emptyList<String>(), sent())
            FakeShell.panel = "panel=ok"
        }
        // With nothing set the page only asks.
        val r = repo("pocket_dmg")
        r.checkPanel()
        assertEquals(listOf(PanelColor.CHECK_ONLY), sent())
        assertEquals(false, r.panelBlocked.value)
        // No answer (the shell died, no root): a failed change, not an unknown service.
        FakeShell.panel = ""
        assertEquals(false, r.setContrast(1.04f))
        FakeShell.on = false
        assertEquals(false, r.setContrast(1.04f))
        assertEquals(false, r.panelBlocked.value)
        FakeShell.panel = "panel=ok"
    }

    private companion object {
        /** Recorded from the version before the panel route. */
        val BEFORE = listOf(
            "service call SurfaceFlinger 1022 f 1.2",
            "service call SurfaceFlinger 1015 i32 1 f 1.0526316 f 0.0 f 0.0 f 0.0 f 0.0 f 1.0526316 f 0.0 f 0.0 f 0.0 f 0.0 f 1.0526316 f 0.0 f -0.05263158 f -0.05263158 f -0.05263158 f 1.0",
            "service call SurfaceFlinger 1015 i32 1 f 1.0947368 f 0.0 f 0.0 f 0.0 f 0.0 f 1.0947368 f 0.0 f 0.0 f 0.0 f 0.0 f 1.0947368 f 0.0 f -0.06329683 f -0.06329683 f -0.06329683 f 1.0",
            "service call SurfaceFlinger 1015 i32 1 f 1.0947368 f 0.0 f 0.0 f 0.0 f 0.0 f 0.7917506 f 0.0 f 0.0 f 0.0 f 0.0 f 0.5022631 f 0.0 f -0.06329683 f -0.045778405 f -0.029040463 f 1.0",
            DisplayState.COMMAND,
            "service call SurfaceFlinger 1015 i32 1 f 1.0947368 f 0.0 f 0.0 f 0.0 f 0.0 f 0.7917506 f 0.0 f 0.0 f 0.0 f 0.0 f 0.5022631 f 0.0 f -0.06329683 f -0.045778405 f -0.029040463 f 1.0",
            DisplayState.COMMAND,
            "service call SurfaceFlinger 1015 i32 1 f 1.0947368 f 0.0 f 0.0 f 0.0 f 0.0 f 0.7917506 f 0.0 f 0.0 f 0.0 f 0.0 f 0.5022631 f 0.0 f -0.06329683 f -0.045778405 f -0.029040463 f 1.0",
            "service call SurfaceFlinger 1022 f 1.2",
            DisplayState.COMMAND,
            "service call SurfaceFlinger 1015 i32 1 f 1.0947368 f 0.0 f 0.0 f 0.0 f 0.0 f 0.7917506 f 0.0 f 0.0 f 0.0 f 0.0 f 0.5022631 f 0.0 f -0.06329683 f -0.045778405 f -0.029040463 f 1.0",
            "service call SurfaceFlinger 1022 f 0.8",
            "service call SurfaceFlinger 1015 i32 1 f 1.0 f 0.0 f 0.0 f 0.0 f 0.0 f 0.72323376 f 0.0 f 0.0 f 0.0 f 0.0 f 0.45879805 f 0.0 f -0.0393 f -0.028423086 f -0.018030763 f 1.0",
            "service call SurfaceFlinger 1015 i32 1 f 0.9693877 f 0.0 f 0.0 f 0.0 f 0.0 f 0.7010939 f 0.0 f 0.0 f 0.0 f 0.0 f 0.4447532 f 0.0 f -0.008687751 f -0.006283275 f -0.0039859232 f 1.0",
            "service call SurfaceFlinger 1015 i32 1 f 0.9693877 f 0.0 f 0.0 f 0.0 f 0.0 f 0.9693877 f 0.0 f 0.0 f 0.0 f 0.0 f 0.9693877 f 0.0 f -0.008687751 f -0.008687751 f -0.008687751 f 1.0",
            "service call SurfaceFlinger 1022 f 1.0",
            "service call SurfaceFlinger 1015 i32 1 f 0.95 f 0.0 f 0.0 f 0.0 f 0.0 f 0.95 f 0.0 f 0.0 f 0.0 f 0.0 f 0.95 f 0.0 f 0.010700002 f 0.010700002 f 0.010700002 f 1.0",
            "service call SurfaceFlinger 1015 i32 0",
        )
    }
}
