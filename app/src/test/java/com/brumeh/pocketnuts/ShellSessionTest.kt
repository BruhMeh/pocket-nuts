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
        val commands = mutableListOf<String>()

        private val stdin = object : OutputStream() {
            val buf = ByteArrayOutputStream()
            override fun write(b: Int) {
                buf.write(b)
                val text = buf.toString()
                if (!text.endsWith("\n} </dev/null\n")) return
                buf.reset()
                val cmd = text.substringAfter("{ { ").substringBefore("\n} 2>&1")
                val marker = Regex("echo (__AYA_RC_[0-9a-f]+__=)").find(text)!!.groupValues[1]
                commands += cmd
                when (val out = reply(cmd)) {
                    null -> Unit
                    "EXIT" -> destroy()
                    else -> { toSession.write("$out\n\n${marker}0\n".toByteArray()); toSession.flush() }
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
        val s = ShellSession { FakeShell { if (it == "id -u") "0" else "out of $it" }.also { shells += it } }
        assertEquals("0", s.exec("id -u", 1_000).output)
        val r = s.exec("cat /sys/x", 1_000)
        assertTrue(r.ok)
        assertEquals("out of cat /sys/x", r.output)
        assertEquals(1, shells.size)
        assertEquals(listOf("id -u", "cat /sys/x"), shells[0].commands)
    }

    @Test fun aDeadShellIsStartedAgain() {
        val shells = mutableListOf<FakeShell>()
        val s = ShellSession { FakeShell { if (it == "exit") "EXIT" else "ok" }.also { shells += it } }
        assertFalse(s.exec("exit", 1_000).ok)
        assertEquals("ok", s.exec("echo ok", 1_000).output)
        assertEquals(2, shells.size)
    }

    @Test fun aTimeoutKillsTheShellAndTheNextCommandGetsANewOne() {
        val shells = mutableListOf<FakeShell>()
        val s = ShellSession { FakeShell { if (it == "sleep 99") null else "ok" }.also { shells += it } }
        val slow = s.exec("sleep 99", 200)
        assertTrue(slow.timedOut)
        assertFalse(shells[0].isAlive)
        assertEquals("ok", s.exec("echo ok", 1_000).output)
        assertEquals(2, shells.size)
    }

    @Test fun aDeniedSuEndsAtOnce() {
        // Magisk's su prints a reason and exits without running anything.
        val s = ShellSession { FakeShell { "EXIT" } }
        val r = s.exec("id -u", 1_000)
        assertEquals(-1, r.exitCode)
        assertFalse(r.timedOut)
    }
}
