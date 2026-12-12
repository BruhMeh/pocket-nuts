package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.shell.ShellSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream

class ShellSessionTest {
    /** A shell that answers each wrapped command through [reply]: text to print, or null to hang. */
    private class FakeShell(val reply: (String) -> String?) : Process() {
        private val toSession = PipedOutputStream()
        private val fromShell = PipedInputStream(toSession, 1 shl 16)
        @Volatile private var alive = true
        val commands = java.util.Collections.synchronizedList(mutableListOf<String>())
        // Replies come from one long-lived thread: a piped stream breaks once its writer thread ends.
        private val replies = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        init {
            Thread {
                runCatching { while (true) { toSession.write(replies.take()); toSession.flush() } }
            }.apply { isDaemon = true; start() }
        }

        private val stdin = object : OutputStream() {
            val buf = ByteArrayOutputStream()
            override fun write(b: Int) {
                buf.write(b)
                val text = buf.toString()
                if (!Regex("echo __AYA_RC_[0-9a-f]+__=\\\$__aya_rc\n$").containsMatchIn(text)) return
                buf.reset()
                val cmd = text.substringAfter("( ").substringBefore("\n) </dev/null")
                val marker = Regex("echo (__AYA_RC_[0-9a-f]+__=)").find(text)!!.groupValues[1]
                commands += cmd
                when (val out = reply(cmd)) {
                    null -> Unit
                    "EXIT" -> destroy()
                    else -> replies.put("$out\n\n${marker}0\n".toByteArray())
                }
            }
        }

        override fun getOutputStream(): OutputStream = stdin
        override fun getInputStream(): InputStream = fromShell
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor(): Int { while (alive) Thread.sleep(5); return 0 }
        override fun exitValue(): Int = if (alive) throw IllegalThreadStateException() else 0
        override fun isAlive() = alive
        override fun destroy() {
            if (!alive) return
            alive = false
            runCatching { toSession.close() }
        }
    }

    @Test fun commandsShareOneProcess() {
        val shells = mutableListOf<FakeShell>()
        val s = ShellSession({ FakeShell { if (it == "id -u") "0" else "out of $it" }.also { shells += it } })
        assertEquals("0", s.exec("id -u", 1_000).output)
        val r = s.exec("cat /sys/x", 1_000)
        assertTrue(r.ok)
        assertEquals("out of cat /sys/x", r.output)
        assertEquals(1, shells.size)
        assertEquals(listOf("id -u", "cat /sys/x"), shells[0].commands)
    }

    @Test fun aDeadShellIsStartedAgain() {
        val shells = mutableListOf<FakeShell>()
        val s = ShellSession({ FakeShell { if (it == "exit") "EXIT" else "ok" }.also { shells += it } })
        assertFalse(s.exec("exit", 1_000).ok)
        assertEquals("ok", s.exec("echo ok", 1_000).output)
        assertEquals(2, shells.size)
    }

    @Test fun aTimeoutKillsTheShellAndTheNextCommandGetsANewOne() {
        val shells = mutableListOf<FakeShell>()
        val s = ShellSession({ FakeShell { if (it == "sleep 99") null else "ok" }.also { shells += it } })
        val slow = s.exec("sleep 99", 200)
        assertTrue(slow.timedOut)
        assertFalse(shells[0].isAlive)
        assertEquals("ok", s.exec("echo ok", 1_000).output)
        assertEquals(2, shells.size)
    }

    @Test fun aDeniedSuEndsAtOnceAndIsReportedRefused() {
        // Magisk's su prints a reason and exits without running anything.
        var refused = 0
        val s = ShellSession({ FakeShell { "EXIT" } }, { refused++ })
        val r = s.exec("id -u", 1_000)
        assertEquals(-1, r.exitCode)
        assertFalse(r.timedOut)
        assertEquals(1, refused)
    }

    @Test fun rootRevokedAfterItWorkedIsReportedOnTheReopen() {
        var granted = true
        var refused = 0
        val s = ShellSession({ FakeShell { if (!granted || it == "die") "EXIT" else "ok" } }, { refused++ })
        assertEquals("ok", s.exec("echo ok", 1_000).output)
        // The running shell ending is not a refusal; the new su being turned away is.
        granted = false
        s.exec("die", 1_000)
        assertEquals(0, refused)
        s.exec("echo ok", 1_000)
        assertEquals(1, refused)
    }

    @Test fun aWriteThatBlocksIsCutAtTheTimeout() {
        val stuck = object : Process() {
            override fun getOutputStream() = object : OutputStream() {
                override fun write(b: Int) = Thread.sleep(60_000)
            }
            override fun getInputStream(): InputStream = PipedInputStream(PipedOutputStream())
            override fun getErrorStream(): InputStream = InputStream.nullInputStream()
            override fun waitFor() = 0
            override fun exitValue() = 0
            override fun isAlive() = true
            override fun destroy() = Unit
        }
        val start = System.currentTimeMillis()
        assertTrue(ShellSession({ stuck }).exec("id -u", 200).timedOut)
        assertTrue(System.currentTimeMillis() - start < 5_000)
    }

    @Test fun concurrentCommandsEachGetTheirOwnOutput() {
        val s = ShellSession({ FakeShell { "out of $it" } })
        val results = java.util.concurrent.ConcurrentHashMap<Int, String>()
        (1..8).map { i -> Thread { results[i] = s.exec("cmd $i", 2_000).output }.apply { start() } }.forEach { it.join() }
        (1..8).forEach { assertEquals("out of cmd $it", results[it]) }
    }
}
