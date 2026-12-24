package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.optimize.ItemState
import com.brumeh.pocketnuts.optimize.ItemStatus
import com.brumeh.pocketnuts.optimize.OptimizationCatalog
import com.brumeh.pocketnuts.optimize.OptimizeUiState
import com.brumeh.pocketnuts.optimize.QtiDataServicesTweak
import com.brumeh.pocketnuts.optimize.RebootPending
import com.brumeh.pocketnuts.ui.actionTooSoon
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RebootOfferTest {
    private val A = "6f1d2c3b-4a59-4e8f-9a0b-1c2d3e4f5a6b"
    private val B = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"

    private fun item(id: String) = OptimizationCatalog.items.first { it.id == id }
    private fun state(id: String, status: ItemStatus, values: Map<String, String> = emptyMap()) = ItemState(item(id), status, values)

    /** The base as the repository keeps it: saved, then read back in some boot. */
    private fun saved(boot: String, vararg changes: Pair<String, ItemStatus>): Pair<String, Set<String>> {
        var base = emptyMap<String, ItemStatus>()
        changes.forEach { (id, before) -> base = RebootPending.noted(base, id, before) }
        return boot to RebootPending.encode(base)
    }

    private fun pending(savedIn: Pair<String, Set<String>>, boot: String, vararg now: ItemState) =
        RebootPending.pending(RebootPending.base(savedIn.first, boot, savedIn.second), now.toList())

    @Test fun anAppliedItemWaitsForTheRebootAndANewBootClearsIt() {
        val s = saved(A, "keep_ram" to ItemStatus.NOT_APPLIED)
        assertEquals(setOf("keep_ram"), pending(s, A, state("keep_ram", ItemStatus.APPLIED)))
        assertEquals(emptySet<String>(), pending(s, B, state("keep_ram", ItemStatus.APPLIED)))
        // Nothing saved yet.
        assertEquals(emptySet<String>(), RebootPending.pending(RebootPending.base(null, A, emptySet()), listOf(state("keep_ram", ItemStatus.APPLIED))))
    }

    @Test fun undoneBeforeTheRebootItWaitsForNothing() {
        // Applied, then undone: the second change keeps the status from before the first.
        val s = saved(A, "app_freezer" to ItemStatus.NOT_APPLIED, "app_freezer" to ItemStatus.APPLIED)
        assertEquals(emptySet<String>(), pending(s, A, state("app_freezer", ItemStatus.NOT_APPLIED)))
        // Undone from applied at boot: waits for the reboot too.
        val off = saved(A, "app_freezer" to ItemStatus.APPLIED)
        assertEquals(setOf("app_freezer"), pending(off, A, state("app_freezer", ItemStatus.NOT_APPLIED)))
    }

    @Test fun aFailedChangeLeavesNothingPending() {
        val s = saved(A, "connectivity_engine" to ItemStatus.NOT_APPLIED)
        assertEquals(emptySet<String>(), pending(s, A, state("connectivity_engine", ItemStatus.NOT_APPLIED)))
    }

    @Test fun anItemTheUserDidNotChangeHereIsNotPending() {
        // Re-applied at boot (no base) or an item that needs no reboot.
        val s = saved(A, "telemetry" to ItemStatus.NOT_APPLIED)
        assertEquals(emptySet<String>(), pending(s, A, state("keep_ram", ItemStatus.APPLIED), state("telemetry", ItemStatus.APPLIED)))
    }

    @Test fun aBrokenSavedEntryIsSkipped() {
        assertEquals(mapOf("keep_ram" to ItemStatus.APPLIED), RebootPending.base(A, A, setOf("keep_ram=APPLIED", "junk", "x=NOPE")))
    }

    @Test fun theButtonWaitsForRunningWorkAndAHalfRemovedPair() {
        val applied = OptimizeUiState(items = listOf(state("keep_ram", ItemStatus.APPLIED)), pending = setOf("keep_ram"), lastChanged = "keep_ram")
        assertTrue(applied.rebootOffer)
        assertTrue(applied.rowOffer("keep_ram"))
        assertFalse(applied.copy(busy = setOf("app_freezer")).rebootOffer)
        assertFalse(applied.copy(bulkRunning = true).rebootOffer)
        assertFalse(applied.copy(pending = emptySet()).rebootOffer)
        // Only the last item changed gets one under its row, and not when it failed.
        assertFalse(applied.copy(lastChanged = "app_freezer").rowOffer("keep_ram"))
        assertFalse(applied.copy(failedItem = "keep_ram").rowOffer("keep_ram"))

        val key = QtiDataServicesTweak.key
        val half = applied.copy(items = applied.items + state("connectivity_engine", ItemStatus.NOT_APPLIED, mapOf(key to "pair 0 1 0")))
        assertFalse(half.rebootOffer)
        // Applied or undone with success: the offer is back.
        val both = applied.copy(items = applied.items + state("connectivity_engine", ItemStatus.APPLIED, mapOf(key to "pair 0 0 0")))
        assertTrue(both.rebootOffer)
        val back = applied.copy(items = applied.items + state("connectivity_engine", ItemStatus.NOT_APPLIED, mapOf(key to "pair 1 1 0")))
        assertTrue(back.rebootOffer)
    }

    @Test fun onlyABootIdIsTakenAsOne() {
        assertEquals(A, RebootPending.bootId(" ${A.uppercase()}\n"))
        assertEquals(null, RebootPending.bootId(""))
        assertEquals(null, RebootPending.bootId("cat: /proc/sys/kernel/random/boot_id: Permission denied"))
        assertEquals(null, RebootPending.bootId(null))
    }

    @Test fun halfGoneIsOnlyOneOfThePair() {
        assertTrue(QtiDataServicesTweak.halfGone("pair 1 0 0"))
        assertTrue(QtiDataServicesTweak.halfGone("pair 0 1 1"))
        assertFalse(QtiDataServicesTweak.halfGone("pair 0 0 0"))
        assertFalse(QtiDataServicesTweak.halfGone("pair 1 1 0"))
        assertFalse(QtiDataServicesTweak.halfGone("0"))
        assertFalse(QtiDataServicesTweak.halfGone(null))
    }

    @Test fun theRebootWaitsFifteenSecondsAfterTheLastChange() {
        assertEquals(15_000L, RebootPending.settleWait(lastChange = 100_000, now = 100_000))
        assertEquals(4_000L, RebootPending.settleWait(lastChange = 100_000, now = 111_000))
        assertEquals(0L, RebootPending.settleWait(lastChange = 100_000, now = 200_000))
        // No change since the app started.
        assertEquals(0L, RebootPending.settleWait(lastChange = 0, now = 50_000))
    }

    @Test fun leavingDuringTheWaitNeverReboots() = runBlocking {
        var rebooted = false
        val job = launch { RebootPending.rebootWhenSettled(lastChange = 1_000, now = 1_000) { rebooted = true; true } }
        yield()
        job.cancel()
        job.join()
        assertFalse(rebooted)
    }

    @Test fun aRefusedRebootReturnsAtOnce() = runBlocking {
        var rebooted = false
        RebootPending.rebootWhenSettled(lastChange = 0, now = 60_000) { rebooted = true; false }
        assertTrue(rebooted)
    }

    @Test fun aConfirmIgnoresATapOnItsActionInItsFirst350Ms() {
        assertTrue(actionTooSoon(openedAt = 1_000, now = 1_000))
        assertTrue(actionTooSoon(openedAt = 1_000, now = 1_349))
        assertFalse(actionTooSoon(openedAt = 1_000, now = 1_350))
    }
}
