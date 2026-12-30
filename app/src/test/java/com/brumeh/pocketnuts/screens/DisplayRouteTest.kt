package com.brumeh.pocketnuts.screens

import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceCatalog
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.optimize.DisplayState
import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.optimize.PanelColor
import com.brumeh.pocketnuts.optimize.RebootPending
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers

/** The kernel's boot id, given by the test: read from the machine, it would not change when a test restarts the device. */
@Implements(RebootPending::class)
class FakeBootId {
    @Implementation fun bootId(raw: String?): String? = id

    companion object {
        /** Null: it cannot be read, and the boot count names the boot. */
        var id: String? = null
    }
}

/** What the display controls send, per model, through the real repository. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class, FakeBootId::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell", "com.brumeh.pocketnuts.optimize"])
class DisplayRouteTest {
    private val app get() = RuntimeEnvironment.getApplication() as PocketNutsApp

    private fun repo(id: String?): OptimizationRepository {
        app.getSharedPreferences("opt_prefs", 0).edit().clear().commit()
        FakeShell.on = true
        FakeShell.onPanel = null
        FakeShell.panel = "panel=ok"
        FakeShell.commands.clear()
        return OptimizationRepository(app, app.shell, profileId = id)
    }

    private fun raw() = FakeShell.commands.filter { it != "id -u" }.also { FakeShell.commands.clear() }

    /** Without the read of the boot a write began in. */
    private fun sent() = raw().filter { "boot_id" !in it }

    private fun bootCount(n: Int) = android.provider.Settings.Global.putInt(app.contentResolver, android.provider.Settings.Global.BOOT_COUNT, n)

    /** Every way the display values are written: sliders, the job, app start, boot, a settings file. */
    private fun everyPath(r: OptimizationRepository): List<String> = runBlocking {
        r.setSaturation(1.2f); r.setBlackLevel(.05f); r.setContrast(1.04f); r.setWarm(true, 100)
        r.reapplyColorMatrix()
        r.restoreMatrixOnStart()
        r.reapplyOncePerBoot()
        r.importSettings(emptySet(), .8f, .02f, .95f, true, false, 50)
        r.setSaturation(1f); r.setBlackLevel(0f); r.setContrast(1f)
        r.reapplyColorMatrix()
        raw()
    }

    @Test fun everyOtherModelSendsTheSameCommands() {
        val others = DeviceCatalog.parse(app.assets.open("devices/devices.json").bufferedReader().readText()).profiles.map { it.id }.filter { it !in ROUTE && it != "pocket_ds" } + null
        assertTrue(others.size > 15)
        for (id in others - "pocket_ace") assertEquals("$id", BEFORE, everyPath(repo(id)))
        assertTrue("pocket_s_mini" in others)
    }

    @Test fun undoAllReachesTheDisplayControlsOnlyOnThisRoute() = runBlocking {
        for ((id, left) in listOf(null to 1.04f) + (ROUTE + "pocket_ace").map { it to 1f }) {
            val r = repo(id)
            r.setContrast(1.04f)
            sent()
            assertTrue(r.panelToStock())
            assertEquals(left, r.contrast)
            assertEquals(if (id == null) emptyList() else listOf(PanelColor().script()), sent())
        }
    }

    @Test fun theRouteSendsOneMatrixAndNothingToSurfaceFlinger() = (ROUTE + "pocket_ace").forEach(::sendsOneMatrix)

    private fun sendsOneMatrix(id: String) = runBlocking {
        val r = repo(id)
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

    /** The Pocket DS: two screens, and Android's Night Light, on or off in [night] ([FakeShell.display]). */
    private fun ds(night: Boolean = false): OptimizationRepository {
        val r = repo("pocket_ds")
        ReflectionHelpers.setField(r, "systemNightLight\$delegate", lazyOf(true))
        night(night)
        return r
    }

    private fun night(on: Boolean, kelvin: Int = 2596) { FakeShell.display = "${if (on) 1 else 0}\n$kelvin\n0\n0\n0\n0\n0\n0" }

    private fun sentToPanel() = sent().filter { "display.qservice" in it }

    @Test fun nightLightIsDrawnOnBothScreensOfThePocketDs() = runBlocking {
        val r = ds()
        val both = PanelColor(contrast = 1.04f, warmIntensity = 100)
        assertTrue(r.setContrast(1.04f))
        assertEquals(listOf(both.script("0 3")), sentToPanel())
        // Its schedule, tile or page turned it on: what the job, app start and boot each send.
        night(true)
        r.reapplyColorMatrix(); r.restoreMatrixOnStart(); r.reapplyOncePerBoot()
        assertEquals(List(3) { both.copy(warm = true).script("0 3") }, sentToPanel())
        // Undo all leaves Android's Night Light, and so its tint.
        assertTrue(r.panelToStock())
        assertEquals(listOf(PanelColor(warm = true, warmIntensity = 100).script("0 3")), sentToPanel())
        // Our switch goes to Android's setting first, then to the panel.
        assertTrue(r.setWarm(true, 100))
        val sent = sent()
        assertTrue("$sent", sent.any { "night_display_activated 1" in it })
        assertEquals(PanelColor(warm = true, warmIntensity = 100).script("0 3"), sent.last())
        night(false)
        r.reapplyColorMatrix()
        assertEquals(listOf(PanelColor(warmIntensity = 100).script("0 3")), sentToPanel())
    }

    @Test fun aBlockedPocketDsStillGoesToStock() = runBlocking {
        val r = ds()
        r.setContrast(1.04f)
        night(true)
        answer("panel=unknown")
        r.reapplyColorMatrix()
        assertTrue(r.panelBlocked.value)
        sent()
        assertTrue(r.panelToStock())
        assertEquals(listOf(PanelColor(warmIntensity = 100).script("0 3")), sentToPanel())
    }

    /** Without root Night Light still works elsewhere; here nothing of it reaches the panel. */
    @Test fun warmToneNeedsRootOnlyWhereWeDrawNightLight() {
        val s = com.brumeh.pocketnuts.optimize.OptimizeUiState(systemNightLight = true)
        assertTrue(s.warmUsable)
        assertFalse(s.copy(panelRoute = true).warmUsable)
        assertTrue(s.copy(panelRoute = true, hasRoot = true).warmUsable)
        assertFalse(s.copy(panelRoute = true, hasRoot = true, panelBlocked = true).warmUsable)
    }

    /** Nothing of ours to take back: no write, which without root would fail. */
    @Test fun undoAllOnThePocketDsWithNothingSet() = runBlocking {
        val r = ds(night = true)
        FakeShell.on = false
        assertTrue(r.panelToStock())
        FakeShell.on = true
        r.setSaturation(1.2f)
        sent()
        assertTrue(r.panelToStock())
        assertEquals(1, sentToPanel().size)
    }

    /** Quick steps of the intensity, which goes to Android's setting and then to the panel: the page follows each, the last one stays. */
    @Test fun quickIntensityStepsOnThePocketDsAllCount() {
        val r = ds(night = true)
        r.rememberWarm(true, 50)
        val before = app.optimizations
        ReflectionHelpers.setField(app, "optimizations", r)
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        try {
            val vm = com.brumeh.pocketnuts.optimize.FixesViewModel(app)
            fun until(done: () -> Boolean) {
                val end = System.nanoTime() + 5_000_000_000
                while (!done()) { assertTrue(System.nanoTime() < end); main.idle(); Thread.sleep(2) }
            }
            until { !vm.state.value.loading }
            FakeShell.commands.clear()
            FakeShell.onPanel = { delay(200); "panel=ok" }
            night(true, DisplayState.kelvinFor(50))
            for (i in 1..8) {
                vm.setWarm(true, 50 + 5 * i)
                repeat(10) { main.idle(); Thread.sleep(10); assertEquals("step $i", 50 + 5 * i, vm.state.value.warmIntensity) }
            }
            until { !r.warmBusy }
            Thread.sleep(50); main.idle()
            assertEquals(90 to 90, vm.state.value.warmIntensity to r.warmIntensity)
            val sent = sent()
            assertEquals(PanelColor(warm = true, warmIntensity = 90).script("0 3"), sent.last { "display.qservice" in it })
            assertTrue("$sent", sent.count { "display.qservice" in it } < 8)
        } finally {
            ReflectionHelpers.setField(app, "optimizations", before)
        }
    }

    /** What goes back after a lost result has the Night Light of now, not of the last write. */
    @Test fun aLostWriteOnThePocketDsPutsNightLightBack() = runBlocking {
        val r = ds()
        r.setContrast(1.04f)
        night(true)
        sent()
        answer("")
        assertFalse(r.setBlackLevel(.05f))
        assertEquals(PanelColor(contrast = 1.04f, warm = true, warmIntensity = 100).script("0 3"), sentToPanel().last())
    }

    /** With re-apply off, a boot leaves our values off: Night Light brings its tint alone, until a control or Tweaks writes them. */
    @Test fun nightLightAloneAfterABootWithReapplyOff() = runBlocking {
        val r = ds()
        r.setContrast(1.04f)
        r.reapplyAtBoot = false
        bootCount(41)
        night(true)
        sent()
        val tint = PanelColor(warm = true, warmIntensity = 100)
        repeat(2) { r.restoreMatrixOnStart() }
        assertEquals(List(2) { tint.script("0 3") }, sentToPanel())
        assertEquals(1.04f, r.contrast)
        // A lost one is no reason to bring them back either.
        answer("")
        r.restoreMatrixOnStart()
        r.restoreMatrixOnStart()
        assertEquals(List(2) { tint.script("0 3") }, sentToPanel())
        r.setBlackLevel(.05f)
        r.restoreMatrixOnStart()
        assertEquals(List(2) { tint.copy(contrast = 1.04f, blackLevel = .05f).script("0 3") }, sentToPanel())
    }

    private fun runJob(attempt: Int = 0) {
        val service = org.robolectric.Robolectric.buildService(com.brumeh.pocketnuts.optimize.DisplayMatrixJob::class.java).get()
        val params = org.robolectric.shadow.api.Shadow.newInstanceOf(android.app.job.JobParameters::class.java)
        ReflectionHelpers.setField(params, "extras", android.os.PersistableBundle().apply { putInt("attempt", attempt) })
        service.onStartJob(params)
        val end = System.nanoTime() + 5_000_000_000
        while (!org.robolectric.Shadows.shadowOf(service).isJobFinished) { assertTrue(System.nanoTime() < end); Thread.sleep(2) }
    }

    private fun jobs() = app.getSystemService(android.app.job.JobScheduler::class.java)

    private fun <T> with(r: OptimizationRepository, block: () -> T): T {
        val was = app.optimizations
        ReflectionHelpers.setField(app, "optimizations", r)
        jobs().cancelAll()
        try { return block() } finally { ReflectionHelpers.setField(app, "optimizations", was) }
    }

    /** A Night Light change that did not reach the panel is tried again, a few times; the watch is on again before the job ends. */
    @Test fun theJobTriesAMissedNightLightAgain() {
        fun waits() = jobs().allPendingJobs.filter { it.id != 1015 }.map { it.minLatencyMillis to it.extras.getInt("attempt") }
        with(ds(night = true)) {
            answer("panel=failed")
            runJob()
            assertTrue("not watching", jobs().allPendingJobs.any { it.id == 1015 })
            assertEquals(listOf(5_000L to 1), waits())
            // It has no watch of its own to renew: that would drop a change just seen.
            jobs().cancelAll()
            FakeShell.on = false
            runJob(attempt = 1)
            assertEquals(listOf(30_000L to 2), waits())
            assertTrue(jobs().allPendingJobs.none { it.id == 1015 })
            jobs().cancelAll()
            runJob(attempt = 3)
            assertEquals(emptyList<Any>(), waits())
            FakeShell.on = true
            sent()
            runJob(attempt = 2)
            assertEquals(1, sentToPanel().size)
            assertEquals(emptyList<Any>(), waits())
        }
    }

    /** Where the system draws the matrix the job ends first and watches again after, and never tries again. */
    @Config(shadows = [FakeShell::class, EndingJob::class])
    @Test fun onlyThisRouteWatchesAgainBeforeTheJobEnds() {
        for (route in listOf(false, true)) with(if (route) ds() else repo(null).also { runBlocking { it.setContrast(1.04f) } }) {
            FakeShell.on = route
            EndingJob.watched = null
            runJob()
            assertEquals(route, EndingJob.watched)
            val end = System.nanoTime() + 5_000_000_000
            while (jobs().allPendingJobs.isEmpty()) { assertTrue(System.nanoTime() < end); Thread.sleep(2) }
            assertEquals(listOf(1015), jobs().allPendingJobs.map { it.id })
        }
    }

    /** What is scheduled at the moment a job says it ended. */
    @org.robolectric.annotation.Implements(android.app.job.JobService::class)
    class EndingJob : org.robolectric.shadows.ShadowJobService() {
        @org.robolectric.annotation.Implementation
        override fun jobFinished(params: android.app.job.JobParameters?, needsReschedule: Boolean) {
            watched = RuntimeEnvironment.getApplication().getSystemService(android.app.job.JobScheduler::class.java).allPendingJobs.any { it.id == 1015 }
            super.jobFinished(params, needsReschedule)
        }

        companion object { @Volatile var watched: Boolean? = null }
    }

    /** The tint alone was to be drawn, but a control is changed first: what the user sees and has saved stays on the panel. */
    @Test fun aTintThatWaitedDoesNotUndoAChange() = runBlocking {
        val r = ds()
        r.setSaturation(1.2f)
        r.reapplyAtBoot = false
        bootCount(41)
        night(true)
        sent()
        val held = CompletableDeferred<Unit>()
        val inside = CompletableDeferred<Unit>()
        FakeShell.onPanel = { inside.complete(Unit); held.await(); "panel=ok" }
        val change = launch(Dispatchers.Default) { r.setContrast(1.04f) }
        inside.await()
        val tint = launch(Dispatchers.Default) { r.restoreMatrixOnStart() }
        delay(200)
        held.complete(Unit)
        change.join(); tint.join()
        val all = PanelColor(saturation = 1.2f, contrast = 1.04f, warm = true, warmIntensity = 100).script("0 3")
        assertEquals(listOf(all, all), sentToPanel())
    }

    /** With no root, a retry starts the process, which fails too: the series goes on where it was, and ends. */
    @Test fun aProcessStartedByARetryDoesNotStartTheSeriesAgain() {
        fun start(): List<Int> {
            app.restoreDisplay()
            Thread.sleep(300)
            return jobs().allPendingJobs.filter { it.id == 1016 }.map { it.extras.getInt("attempt") }
        }
        // Re-apply off: no wait for the boot's.
        with(ds(night = true).also { it.reapplyAtBoot = false }) {
            FakeShell.on = false
            assertEquals(listOf(1), start())
            com.brumeh.pocketnuts.optimize.DisplayMatrixJob.retry(app, 3)
            assertEquals(listOf(3), start())
        }
        with(repo(null)) {
            FakeShell.on = false
            assertEquals(emptyList<Int>(), start())
        }
    }

    /** The job watches Night Light with nothing set here; without a Night Light on this route there is nothing to watch. */
    @Test fun nightLightIsWatchedWithNothingElseSet() {
        val jobs = app.getSystemService(android.app.job.JobScheduler::class.java)
        val was = app.optimizations
        try {
            for ((r, watched) in listOf(ds() to true, repo("pocket_s") to false, repo(null) to false)) {
                ReflectionHelpers.setField(app, "optimizations", r)
                com.brumeh.pocketnuts.optimize.DisplayMatrixJob.schedule(app)
                val keys = jobs.allPendingJobs.firstOrNull { it.id == 1015 }?.triggerContentUris?.map { it.uri.lastPathSegment }.orEmpty()
                assertEquals(watched, "night_display_activated" in keys && "night_display_color_temperature" in keys)
                assertEquals(watched, r.hasBootWork)
            }
        } finally {
            ReflectionHelpers.setField(app, "optimizations", was)
        }
    }

    /** Contrast 1.04 set and on, with [answers] for the scripts after it (then "ok"). */
    private fun withContrast(vararg answers: String): OptimizationRepository {
        val r = repo("pocket_dmg")
        assertTrue(runBlocking { r.setContrast(1.04f) })
        sent()
        answer(*answers)
        return r
    }

    private fun answer(vararg answers: String) {
        val left = answers.toMutableList()
        FakeShell.onPanel = { left.removeFirstOrNull() ?: "panel=ok" }
    }

    private val contrast = PanelColor(contrast = 1.04f)

    @After fun plainAnswers() {
        FakeShell.onPanel = null
        FakeShell.on = true
        bootCount(0)
        FakeBootId.id = null
        FakeShell.display = ""
    }

    /** The app started again in the same boot: what it left on disk, a new repository. */
    private fun restarted() = OptimizationRepository(app, app.shell, profileId = "pocket_dmg")

    @Test fun anUnknownServiceBlocksTheControlsAndKeepsTheValues() = runBlocking {
        val r = withContrast("panel=unknown", "panel=unknown")
        assertFalse(r.setBlackLevel(.05f))
        assertTrue(r.panelBlocked.value)
        assertEquals(1.04f to 0f, r.contrast to r.blackLevel)
        sent()
        // No other color is written while the app lives.
        assertFalse(r.setSaturation(1.2f))
        r.reapplyColorMatrix(); r.checkPanel()
        assertEquals(emptyList<String>(), sent())
        // The contrast is still on: stock has to be written, and is not reached while that fails.
        assertFalse(r.panelToStock())
        assertEquals(listOf(PanelColor().script()), sent())
        assertEquals(1.04f, r.contrast)
        assertTrue(r.panelToStock())
        assertEquals(1f, r.contrast)
    }

    @Test fun afterARebootABlockedServiceHasNothingToTurnOff() = runBlocking {
        withContrast()
        bootCount(41)
        val r = restarted()
        answer("panel=unknown")
        r.reapplyOncePerBoot()
        sent()
        assertTrue(r.panelBlocked.value && r.panelToStock())
        assertEquals(emptyList<String>(), sent())
        assertEquals(1f, r.contrast)
    }

    /** The matrix does not outlive a restart, so neither does a write that was not settled before it. */
    @Test fun aRestartSettlesAPendingWrite() = runBlocking {
        for (byId in listOf(false, true)) for (boot in listOf(false, true)) {
            fun startBoot(n: Int) { bootCount(n); FakeBootId.id = if (byId) "01234567-89ab-cdef-0123-0000000000%02d".format(n) else null }
            startBoot(0)
            withContrast("", "").run { reapplyAtBoot = boot; assertFalse(setBlackLevel(.05f)) }
            startBoot(41)
            // Not re-applied when the user does not want it.
            sent()
            restarted().restoreMatrixOnStart()
            assertEquals(if (boot) listOf(contrast.script()) else emptyList(), sent())
            // The firmware was updated: nothing is on, and nothing is owed.
            startBoot(42)
            val r = restarted()
            answer("panel=unknown", "panel=unknown")
            r.reapplyColorMatrix()
            assertTrue(r.panelBlocked.value)
            sent()
            assertTrue(r.panelToStock())
            assertEquals(emptyList<String>(), sent())
            assertFalse(r.ownsMatrix)
        }
    }

    /** The kernel's id could be read only at one of the two: the boot count decides. */
    @Test fun aPendingWriteNamedTheOtherWay() = runBlocking {
        val prefs = app.getSharedPreferences("opt_prefs", 0)
        for ((count, owed) in listOf(7 to true, 8 to false)) {
            repo("pocket_dmg")
            prefs.edit().putString("panel_pending_boot", "01234567-89ab-cdef-0123-456789abcdef 7").commit()
            bootCount(count)
            restarted().run { reapplyAtBoot = false; restoreMatrixOnStart(); assertFalse(ownsMatrix) }
            assertEquals(if (owed) listOf(PanelColor().script()) else emptyList(), sent())
        }
    }

    /** At boot the color comes after everything else, in one shell call whatever its result: the broadcast waits for it. */
    @Test fun atBootTheColorIsLastAndTriedOnce() = runBlocking {
        val r = withContrast()
        r.want(com.brumeh.pocketnuts.optimize.OptimizationCatalog.items.first { it.id == "keep_ram" })
        bootCount(41)
        answer("")
        r.reapplyOncePerBoot()
        val sent = sent()
        assertEquals(listOf(contrast.script()), sent.filter { "display.qservice" in it })
        assertEquals(contrast.script(), sent.last())
        // The status read, then what puts the item back.
        assertTrue("$sent", sent.size > 2)
        // Still marked: the next start settles it.
        val prefs = app.getSharedPreferences("opt_prefs", 0)
        assertTrue("panel_pending_boot" in prefs.all)
        restarted().restoreMatrixOnStart()
        assertEquals(listOf(contrast.script()), sent())
        assertFalse("panel_pending_boot" in prefs.all)
    }

    /** Out of time while it waits for another write: it ends there, and writes nothing later. */
    @Test fun aBootOutOfTimeStartsNoWrite() = runBlocking {
        val r = withContrast()
        val held = CompletableDeferred<Unit>()
        val inside = CompletableDeferred<Unit>()
        FakeShell.onPanel = { inside.complete(Unit); kotlinx.coroutines.withTimeoutOrNull(10_000) { held.await() }; "panel=ok" }
        val other = launch(Dispatchers.Default) { r.setBlackLevel(.05f) }
        inside.await()
        val start = System.nanoTime()
        kotlinx.coroutines.withTimeoutOrNull(100) { r.reapplyColorMatrix() }
        assertTrue(System.nanoTime() - start < 3_000_000_000)
        held.complete(Unit)
        other.join()
        assertEquals(1, sent().size)
    }

    /** App start leaves the color to the boot re-apply, which may still be busy with the rest; only where we draw it. */
    @Test fun appStartWaitsForTheBootReapply() = runBlocking {
        val r = withContrast()
        assertFalse(r.colorWaitsForBoot)
        bootCount(41)
        assertTrue(r.colorWaitsForBoot)
        r.reapplyAtBoot = false
        assertFalse(r.colorWaitsForBoot)
        r.reapplyAtBoot = true
        r.reapplyOncePerBoot()
        assertFalse(r.colorWaitsForBoot)
        val other = repo(null)
        other.setContrast(1.04f)
        bootCount(42)
        assertFalse(other.colorWaitsForBoot)
    }

    /** Inversion and correction do not replace the black level on this route: its help does not say so. */
    @Test fun theRouteDecidesTheBlackLevelHelp() {
        val s = com.brumeh.pocketnuts.optimize.OptimizeUiState()
        assertEquals(com.brumeh.pocketnuts.R.string.disp_black_level_more, s.blackLevelMore)
        assertEquals(com.brumeh.pocketnuts.R.string.disp_black_level_more_panel, s.copy(panelRoute = true).blackLevelMore)
    }

    /** One refused write is not a service that works otherwise: off now, so the saved values go back, and nothing blocks. */
    @Test fun aRefusedWriteKeepsTheValues() = runBlocking {
        val r = withContrast("panel=refused")
        assertFalse(r.setBlackLevel(.05f))
        assertEquals(listOf(contrast.copy(blackLevel = .05f).script(), contrast.script()), sent())
        assertEquals(1.04f to 0f, r.contrast to r.blackLevel)
        assertFalse(r.panelBlocked.value)
        // Refused again, all is off; the values are still saved, and written by the next change.
        answer("panel=refused", "panel=refused")
        assertFalse(r.setBlackLevel(.05f))
        assertEquals(1.04f, r.contrast)
        assertFalse(r.panelBlocked.value)
        assertTrue(r.setBlackLevel(.05f))
        // With stock saved, off is what is saved: one write.
        val stock = repo("pocket_dmg")
        answer("panel=refused")
        assertFalse(stock.setContrast(1.04f))
        assertEquals(1, sent().size)
        assertFalse(stock.ownsMatrix || stock.panelBlocked.value)
    }

    /** The flag goes to disk before the write: not on the page's thread. */
    @Test fun aChangeLeavesTheCallersThread() = runBlocking {
        val r = repo("pocket_dmg")
        var on: Thread? = null
        FakeShell.onPanel = { on = Thread.currentThread(); "panel=ok" }
        assertTrue(r.setContrast(1.04f))
        assertTrue(on != null && on !== Thread.currentThread())
    }

    /** A matrix not kept as sent and turned off again: the panel is at stock, so the saved values are too. */
    @Test fun aWrongReadBackLeavesPanelAndValuesAtStock() = runBlocking {
        val r = withContrast("panel=wrong")
        assertFalse(r.setBlackLevel(.05f))
        assertTrue(r.panelBlocked.value)
        assertEquals(1f to 0f, r.contrast to r.blackLevel)
        assertFalse(r.ownsMatrix)
        sent()
        restarted().restoreMatrixOnStart()
        assertEquals(emptyList<String>(), sent())
    }

    /** Nothing was written (no answer to the check, no root): the change failed, nothing is blocked or owed. */
    @Test fun aFailedCheckChangesNothing() = runBlocking {
        val r = withContrast("panel=failed")
        assertFalse(r.setContrast(1f))
        assertEquals(1, sent().size)
        assertFalse(r.panelBlocked.value)
        assertEquals(1.04f, r.contrast)
        val stock = repo("pocket_dmg")
        answer("panel=failed")
        assertFalse(stock.setContrast(1.04f))
        FakeShell.on = false
        assertFalse(stock.setContrast(1.04f))
        assertFalse(stock.panelBlocked.value || stock.ownsMatrix)
    }

    /** With nothing set the page only asks. */
    @Test fun thePageAsksWithNothingSet() = runBlocking {
        val r = repo("pocket_dmg")
        r.checkPanel()
        assertEquals(listOf(PanelColor.checkOnly()), sent())
        assertFalse(r.panelBlocked.value)
    }

    /** The shell died after the write, or the matrix did not turn off after a bad read-back: the saved values go back once. */
    @Test fun aLostResultPutsTheSavedValuesBack() = runBlocking {
        for (lost in listOf("", "panel=lost")) {
            val r = withContrast(lost)
            assertFalse(r.setBlackLevel(.05f))
            assertEquals(listOf(contrast.copy(blackLevel = .05f).script(), contrast.script()), sent())
            assertEquals(1.04f to 0f, r.contrast to r.blackLevel)
            assertFalse(r.panelBlocked.value)
            // Settled: stock then needs one write and owes nothing.
            assertTrue(r.setContrast(1f))
            assertFalse(r.ownsMatrix)
        }
    }

    /** The shell stays dead: whatever runs next writes the saved values, off when they are at stock. */
    @Test fun aWriteStillPendingIsSettledLater() {
        val later = listOf<suspend (OptimizationRepository) -> Unit>(
            { it.restoreMatrixOnStart() }, { it.reapplyOncePerBoot() }, { it.reapplyColorMatrix() }, { assertTrue(it.panelToStock()) },
        )
        for (settle in later) runBlocking {
            val first = repo("pocket_dmg")
            var onDisk = ""
            FakeShell.onPanel = {
                onDisk = java.io.File(app.dataDir, "shared_prefs/opt_prefs.xml").takeIf { it.exists() }?.readText().orEmpty()
                ""
            }
            assertFalse(first.setContrast(1.04f))
            // On disk before the script ran: the app can be killed while it does.
            assertTrue(onDisk, "panel_pending" in onDisk)
            sent()
            answer()
            val r = restarted()
            assertTrue(r.ownsMatrix && r.hasBootWork)
            settle(r)
            assertEquals(listOf(PanelColor().script()), sent())
            assertFalse(r.ownsMatrix)
        }
        // The other way round: turning off was lost, the contrast is still the saved value. Whatever the boot setting.
        runBlocking {
            val r = withContrast("", "")
            r.reapplyAtBoot = false
            assertFalse(r.setContrast(1f))
            sent()
            restarted().restoreMatrixOnStart()
            assertEquals(listOf(contrast.script()), sent())
        }
    }

    /** The tile closes, or the page's view model ends, while the script runs. */
    @Test fun aCancelledChangeIsStillSaved() = runBlocking {
        val r = repo("pocket_dmg")
        val running = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        FakeShell.onPanel = { running.complete(Unit); done.await(); "panel=ok" }
        val job = launch(Dispatchers.Default) { r.setContrast(1.04f) }
        running.await()
        job.cancel()
        done.complete(Unit)
        job.join()
        assertEquals(1.04f, r.contrast)
        assertTrue(r.setContrast(1f))
        assertFalse(r.ownsMatrix)
    }

    /** The second is built from what the first saved, and runs after it. */
    @Test fun twoChangesAtOnceKeepBoth() = runBlocking {
        val r = repo("pocket_dmg")
        val inside = java.util.concurrent.atomic.AtomicInteger()
        FakeShell.onPanel = { assertEquals(1, inside.incrementAndGet()); delay(50); inside.decrementAndGet(); "panel=ok" }
        listOf(launch(Dispatchers.Default) { r.setContrast(1.04f) }, launch(Dispatchers.Default) { r.setBlackLevel(.05f) }).forEach { it.join() }
        assertEquals(1.04f to .05f, r.contrast to r.blackLevel)
        assertEquals(contrast.copy(blackLevel = .05f).script(), sent().last())
    }

    /** Contrast 0.99 being written until [test] ends; what is asked in it waits. Returns once all is written. */
    private fun whileWriting(test: suspend kotlinx.coroutines.CoroutineScope.(OptimizationRepository) -> Unit): OptimizationRepository = runBlocking {
        val r = repo("pocket_dmg")
        val running = CompletableDeferred<Unit>()
        val held = CompletableDeferred<Unit>()
        FakeShell.onPanel = { running.complete(Unit); held.await(); "panel=ok" }
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        scope.ask { r.setContrast(.99f) }
        running.await()
        sent()
        test(scope, r)
        held.complete(Unit)
        while (r.panelBusy) delay(5)
        r
    }

    /** As the page does it: asked before the next line runs. */
    private fun kotlinx.coroutines.CoroutineScope.ask(change: suspend () -> Boolean) = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { change() }

    /** Any number of changes, also of another control, become one more write; all of them count. */
    @Test fun changesThatWaitAreOneWrite() {
        val r = whileWriting { r ->
            for (i in 98 downTo 95) ask { r.setContrast(i / 100f) }
            ask { r.setSaturation(1.2f) }
            ask { r.setWarm(true, 80) }
            assertEquals(PanelColor(saturation = 1.2f, contrast = .95f, warm = true, warmIntensity = 80), r.panelShown.value)
        }
        val all = PanelColor(saturation = 1.2f, contrast = .95f, warm = true, warmIntensity = 80)
        assertEquals(listOf(all.script()), sent())
        assertEquals(all, r.panelShown.value)
        assertEquals(.95f to 1.2f, r.contrast to r.saturation)
    }

    /** The page's view model ends with a change still waiting: it is written all the same. */
    @Test fun aWaitingChangeOutlivesThePage() {
        val r = whileWriting { r -> ask { r.setContrast(.95f) }.cancel() }
        assertEquals(.95f, r.contrast)
        assertEquals(listOf(PanelColor(contrast = .95f).script()), sent())
    }

    /** Undo all takes what waits with it, and what is asked after it starts from stock. */
    @Test fun undoAllEndsWhatWaits() {
        val r = whileWriting { r -> ask { r.setSaturation(1.2f) }; ask { r.panelToStock() } }
        assertEquals(listOf(PanelColor().script()), sent())
        assertFalse(r.ownsMatrix)
        assertEquals(1f, r.saturation)
        val after = whileWriting { r -> ask { r.setSaturation(1.2f) }; ask { r.panelToStock() }; ask { r.setBlackLevel(.05f) } }
        assertEquals(listOf(PanelColor(blackLevel = .05f).script()), sent())
        assertEquals(1f to .05f, after.contrast to after.blackLevel)
    }

    /** Killed with a change waiting: the next start writes it, once. */
    @Test fun aWaitingChangeOutlivesTheApp() {
        for ((answer, scripts) in listOf("panel=ok" to listOf(.95f), "" to listOf(.95f, 1f))) whileWriting { r ->
            val old = FakeShell.onPanel
            ask { r.setContrast(.95f) }
            FakeShell.onPanel = { answer }
            sent()
            restarted().restoreMatrixOnStart()
            assertEquals(scripts.map { PanelColor(contrast = it).script() }, sent())
            restarted().restoreMatrixOnStart()
            assertEquals(listOf(PanelColor(contrast = scripts.last()).script()), sent())
            FakeShell.onPanel = old
        }
        // Undone last: stock, not what was there before.
        whileWriting { r ->
            val old = FakeShell.onPanel
            ask { r.panelToStock() }
            answer()
            sent()
            restarted().restoreMatrixOnStart()
            assertEquals(listOf(PanelColor().script()), sent())
            FakeShell.onPanel = old
        }
        // Not over a restart of the device: the saved values come back then.
        whileWriting { r ->
            val old = FakeShell.onPanel
            ask { r.setContrast(.95f) }
            answer()
            bootCount(41)
            sent()
            restarted().run { restoreMatrixOnStart(); assertFalse(ownsMatrix) }
            assertEquals(emptyList<String>(), sent())
            FakeShell.onPanel = old
            bootCount(0)
        }
    }

    /** A write that fails with another control's change waiting: it goes along with that one, once more. */
    @Test fun aFailedChangeGoesWithTheNextOne() {
        val both = PanelColor(saturation = 1.2f, contrast = .95f)
        for (second in listOf(true, false)) runBlocking {
            val r = repo("pocket_dmg")
            val running = CompletableDeferred<Unit>()
            val held = CompletableDeferred<Unit>()
            var n = 0
            FakeShell.onPanel = { running.complete(Unit); held.await(); if (++n == 2 && second) "panel=ok" else "panel=failed" }
            val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
            scope.ask { r.setSaturation(1.2f) }
            running.await()
            var ok: Boolean? = null
            scope.ask { r.setContrast(.95f).also { ok = it } }
            held.complete(Unit)
            while (r.panelBusy || ok == null) delay(5)
            assertEquals(listOf(PanelColor(saturation = 1.2f), both).map { it.script() }, sent())
            assertEquals(second, ok)
            assertEquals(if (second) both else PanelColor(), r.panelShown.value)
        }
    }

    /** The second try fails too, with a third change waiting: that one is written, and the failure is still said. */
    @Test fun aFailureIsSaidAfterTheLastWrite() = runBlocking {
        val r = repo("pocket_dmg")
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        val results = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val asks = mutableListOf<suspend () -> Boolean>({ r.setContrast(.95f) }, { r.setBlackLevel(.05f) })
        var n = 0
        FakeShell.onPanel = {
            n++
            asks.removeFirstOrNull()?.let { next -> scope.launch(Dispatchers.Default, kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { results += next() } }
            if (n < 3) "panel=failed" else "panel=ok"
        }
        r.setSaturation(1.2f)
        while (r.panelBusy || results.size < 2) delay(5)
        assertEquals(3, sent().size)
        assertFalse(results.last())
        assertEquals(PanelColor(blackLevel = .05f), r.panelShown.value)
        // Said once: the next change is on its own.
        assertTrue(r.setContrast(.95f))
    }

    /** The write failed before the page heard of the new value: the slider goes back all the same. */
    @Test fun aFailureFasterThanThePage() {
        val r = repo("pocket_dmg")
        val before = app.optimizations
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        ReflectionHelpers.setField(app, "optimizations", r)
        // First in line for each new value, it keeps the main thread busy until the old one is back.
        val busy = kotlinx.coroutines.CoroutineScope(Dispatchers.Main.immediate + kotlinx.coroutines.Job())
        busy.launch { r.panelShown.collect { while (r.panelShown.value != PanelColor()) Thread.sleep(2) } }
        try {
            val vm = com.brumeh.pocketnuts.optimize.OptimizeViewModel(app)
            val end = System.nanoTime() + 5_000_000_000
            while (vm.state.value.loading) { assertTrue(System.nanoTime() < end); main.idle(); Thread.sleep(2) }
            FakeShell.onPanel = { "panel=failed" }
            for (change in listOf<() -> Unit>({ vm.setContrast(.95f) }, { vm.setSaturation(1.2f) }, { vm.setBlackLevel(.05f) }, { vm.setWarm(true, 80) })) {
                change()
                while (r.panelBusy) { assertTrue(System.nanoTime() < end); Thread.sleep(2) }
                repeat(10) { main.idle(); Thread.sleep(5) }
                val s = vm.state.value
                assertEquals(PanelColor(), PanelColor(s.saturation, s.blackLevel, s.contrast, s.warmTone, s.warmIntensity))
                assertTrue(s.displayFailed)
            }
        } finally {
            busy.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
            ReflectionHelpers.setField(app, "optimizations", before)
        }
    }

    /** A contrast that fails after the warm tone was pressed: the warm tone working does not take the message away. */
    @Test fun aWarmToneThatWorksKeepsAnothersFailure() {
        val r = ds(night = true)
        // Already on: turned on, it would wait for Android's fade.
        assertTrue(runBlocking { r.setWarm(true, 83) })
        val before = app.optimizations
        val main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        ReflectionHelpers.setField(app, "optimizations", r)
        try {
            val vm = com.brumeh.pocketnuts.optimize.OptimizeViewModel(app)
            fun wait(what: String, done: () -> Boolean) {
                val end = System.nanoTime() + 5_000_000_000
                while (!done()) { assertTrue(what, System.nanoTime() < end); main.idle(); Thread.sleep(2) }
            }
            wait("loaded") { !vm.state.value.loading }
            val held = List(2) { CompletableDeferred<String>() }
            val n = java.util.concurrent.atomic.AtomicInteger()
            FakeShell.onPanel = { held[n.getAndIncrement()].await() }
            vm.setContrast(.95f)
            wait("the contrast is being written") { n.get() == 1 }
            vm.setWarm(true, 40)
            held[0].complete("panel=failed")
            wait("the failure shows") { vm.state.value.displayFailed }
            held[1].complete("panel=ok")
            wait("the warm tone is on") { !r.warmBusy }
            repeat(10) { main.idle(); Thread.sleep(5) }
            assertEquals(2, n.get())
            assertTrue(vm.state.value.displayFailed)
            // Pressed with the message up, a warm tone that works takes it away.
            FakeShell.onPanel = null
            vm.setWarm(true, 60)
            wait("the message goes") { !vm.state.value.displayFailed }
        } finally {
            ReflectionHelpers.setField(app, "optimizations", before)
        }
    }

    /** The warm tile tapped again while its write runs turns the tint back off, at the intensity asked for last. */
    @Test fun aSecondTapOnTheTileCounts() = runBlocking {
        val r = repo("pocket_dmg")
        val before = app.optimizations
        ReflectionHelpers.setField(app, "optimizations", r)
        try {
            val running = CompletableDeferred<Unit>()
            val held = CompletableDeferred<Unit>()
            FakeShell.onPanel = { running.complete(Unit); held.await(); "panel=ok" }
            val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
            scope.ask { r.setWarm(false, 40) }
            running.await()
            val tile = org.robolectric.Robolectric.setupService(com.brumeh.pocketnuts.optimize.WarmToneTile::class.java)
            for (warm in listOf(true, false)) {
                tile.onClick()
                kotlinx.coroutines.withTimeout(5_000) { while (r.panelShown.value != PanelColor(warm = warm, warmIntensity = 40)) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); delay(5) } }
            }
            held.complete(Unit)
            while (r.panelBusy) delay(5)
            assertFalse(r.warmTone)
        } finally {
            ReflectionHelpers.setField(app, "optimizations", before)
        }
    }

    /** Killed between two writes, nothing is pending: what was asked for then is not for a later start. */
    @Test fun whatWasAskedIsNotKeptWithNothingPending() = runBlocking {
        repo("pocket_dmg")
        val prefs = app.getSharedPreferences("opt_prefs", 0)
        prefs.edit().putString("panel_asked", PanelColor(contrast = .95f).format()).commit()
        val r = restarted()
        assertFalse("panel_asked" in prefs.all)
        r.restoreMatrixOnStart()
        assertEquals(emptyList<String>(), sent())
    }

    /** The app itself picks the route from the model it runs on, and settles a pending write when it starts. */
    @Test fun theAppUsesTheRouteOnADmgOnly() {
        val held = DeviceInfo::class.java.getDeclaredField("current\$delegate").apply { isAccessible = true }.get(null)
        val before = ReflectionHelpers.getField<Any?>(held, "_value")
        try {
            for ((info, route) in listOf(Handheld.KPA_INFO to false, Handheld.DMG_INFO to true)) {
                ReflectionHelpers.setField(held, "_value", info)
                app.onCreate()
                assertEquals(info.model, route, app.optimizations.panelRoute)
            }
        } finally {
            ReflectionHelpers.setField(held, "_value", before)
        }
    }

    private companion object {
        val ROUTE = listOf("pocket_dmg", "pocket_s")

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
