package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.optimize.BootRetryJob
import com.brumeh.pocketnuts.shell.BackendKind
import com.brumeh.pocketnuts.shell.ProcessShell
import com.brumeh.pocketnuts.shell.ShellResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellProbeTest {
    /** Like xsu right after boot: not usable at first, then works once SELinux is relaxed. */
    private class LateShell : ProcessShell() {
        var present = false
        var uid = "10123"
        var probes = 0
        override val kind = BackendKind.XSU
        override fun binaryPresent() = present
        override fun argv(wrappedCommand: String) = listOf(wrappedCommand)
        override suspend fun exec(command: String, timeoutMs: Long): ShellResult {
            probes++
            return ShellResult(0, uid)
        }
    }

    @Test fun aFailedProbeIsTriedAgainLater() = runBlocking {
        val s = LateShell()
        assertFalse(s.isReady())
        s.present = true
        assertFalse(s.isReady())
        s.uid = "0"
        assertTrue(s.isReady())
    }

    @Test fun aWorkingBackendIsProbedOnce() = runBlocking {
        val s = LateShell().apply { present = true; uid = "0" }
        assertTrue(s.isReady())
        assertTrue(s.isReady())
        assertEquals(1, s.probes)
    }

    @Test fun bootRetriesStopAfterAboutTwoMinutes() {
        val delays = generateSequence(0) { it + 1 }.map { BootRetryJob.delayFor(it) }.takeWhile { it != null }.map { it!! }.toList()
        assertTrue(delays.first() <= 5_000)
        assertTrue(delays.sum() in 60_000L..180_000L)
        assertNull(BootRetryJob.delayFor(delays.size))
    }
}
