package com.brumeh.pocketnuts.screens

import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.device.DeviceCatalog
import com.brumeh.pocketnuts.device.DeviceInfo
import com.brumeh.pocketnuts.optimize.DisplayState
import com.brumeh.pocketnuts.optimize.OptimizationRepository
import com.brumeh.pocketnuts.optimize.PanelColor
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
import org.robolectric.util.ReflectionHelpers

/** What the display controls send, per model, through the real repository. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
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
        val others = DeviceCatalog.parse(app.assets.open("devices/devices.json").bufferedReader().readText()).profiles.map { it.id }.filter { it !in ROUTE } + null
        assertTrue(others.size > 15)
        for (id in others) assertEquals("$id", BEFORE, everyPath(repo(id)))
    }

    @Test fun undoAllReachesTheDisplayControlsOnlyOnThisRoute() = runBlocking {
        for ((id, left) in listOf(null to 1.04f) + ROUTE.map { it to 1f }) {
            val r = repo(id)
            r.setContrast(1.04f)
            sent()
            assertTrue(r.panelToStock())
            assertEquals(left, r.contrast)
            assertEquals(if (id == null) emptyList() else listOf(PanelColor().script()), sent())
        }
    }

    @Test fun theRouteSendsOneMatrixAndNothingToSurfaceFlinger() = ROUTE.forEach(::sendsOneMatrix)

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
        for (boot in listOf(false, true)) {
            bootCount(0)
            withContrast("", "").run { reapplyAtBoot = boot; assertFalse(setBlackLevel(.05f)) }
            bootCount(41)
            // Not re-applied when the user does not want it.
            sent()
            restarted().restoreMatrixOnStart()
            assertEquals(if (boot) listOf(contrast.script()) else emptyList(), sent())
            // The firmware was updated: nothing is on, and nothing is owed.
            bootCount(42)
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
        assertEquals(listOf(PanelColor.CHECK_ONLY), sent())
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
