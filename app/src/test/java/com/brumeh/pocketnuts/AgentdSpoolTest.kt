package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.shell.AgentdShell
import com.brumeh.pocketnuts.shell.AgentdSpool
import com.brumeh.pocketnuts.shell.CommandWrapper
import com.brumeh.pocketnuts.shell.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentdSpoolTest {
    private val marker = CommandWrapper.newMarker()
    private val out = AgentdSpool.path(marker)

    @Test fun everyCallFitsTheDaemonsOneKilobyteRead() {
        // The longest command sent inline, wrapped for the spool and for the exit code.
        val longest = "x".repeat(AgentdShell.MAX_INLINE)
        assertTrue(CommandWrapper.wrap(AgentdSpool.run(longest, out), marker).length < 1024)
        assertTrue(CommandWrapper.wrap(AgentdSpool.chunk(out, 99), marker).length < 1024)
        assertTrue(out.startsWith("/data/local/tmp/pocketnuts-") && out.endsWith(".out") && ' ' !in out)
    }

    @Test fun shortOutputComesInTheFirstReply() {
        assertEquals(12 to "package:a.b", AgentdSpool.head("n=12\npackage:a.b"))
        assertEquals(0 to "", AgentdSpool.head("n=0"))
        // Too long for one reply: only the size.
        assertEquals(15000 to null, AgentdSpool.head("n=15000"))
        assertEquals(17, AgentdSpool.chunks(15000))
        // Not the spool's reply (the daemon failed before it ran): left to the caller.
        assertNull(AgentdSpool.head("AYANEO root service unavailable"))
    }

    @Test fun piecesKeepTheirOwnNewlines() {
        // A piece ending in a newline, after CommandWrapper took off its own echo and one newline.
        val piece = "package:a.b\npackage:c.d\n"
        val parsed = CommandWrapper.parse(piece + ".\n" + "\n" + marker + "0", marker)!!.output
        assertEquals(piece, AgentdSpool.unchunk(parsed))
    }

    /** A daemon that runs nothing but answers like `sh` would, recording each call. */
    private class FakeDaemon(val reply: (String) -> ShellResult) {
        val calls = mutableListOf<String>()
        fun call(cmd: String, @Suppress("UNUSED_PARAMETER") t: Long): ShellResult = reply(cmd).also { calls += cmd }
    }

    @Test fun withoutWriteAccessTheCommandRunsOnceThePlainWayAndSpoolingStops() {
        // The redirect fails, so the block does not run; the size line still prints, without a number.
        val daemon = FakeDaemon { cmd ->
            when {
                cmd.startsWith("__o=") -> ShellResult(1, "sh: can't create $out: Permission denied\nwc: $out: No such file\nn=")
                cmd.startsWith("echo ok > ") -> ShellResult(1, "sh: can't create $out: Permission denied")
                else -> ShellResult(0, "1")
            }
        }
        val (r, spool) = AgentdSpool.exec("echo 1 > /sys/x", out, 5_000, spool = true, call = daemon::call)
        assertEquals(ShellResult(0, "1"), r)
        assertFalse(spool)
        // The write test, then the command the plain way.
        assertEquals("echo 1 > /sys/x", daemon.calls.last())
        assertEquals(3, daemon.calls.size)
        // Later commands of the process go the plain way at once.
        val later = FakeDaemon { ShellResult(0, "ok") }
        assertEquals(ShellResult(0, "ok") to false, AgentdSpool.exec("id -u", out, 5_000, spool = false, call = later::call))
        assertEquals(listOf("id -u"), later.calls)
    }

    @Test fun aStrayReplyDoesNotTurnSpoolingOff() {
        // A reply that is not this call's (another command's size line under its own output), while the
        // daemon can write the file: this call fails, the command is not run again, spooling stays on.
        val daemon = FakeDaemon { cmd ->
            when {
                cmd.startsWith("__o=") -> ShellResult(-1, "Success\nn=812")
                cmd.startsWith("echo ok > ") -> ShellResult(0, "ok")
                else -> ShellResult(0, "")
            }
        }
        val (r, spool) = AgentdSpool.exec("pm list packages", out, 5_000, spool = true, call = daemon::call)
        assertEquals(-1, r.exitCode)
        assertTrue(spool)
        assertEquals(2, daemon.calls.size)
    }

    @Test fun anotherCommandsReplyIsRejected() {
        // The MICRO 2's Debloat read came back with the clock loop's lines under its own exit code.
        val loop = "fg|topResumedActivity=x\n/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq:1075200"
        val inline = FakeDaemon { cmd -> if (cmd.startsWith("__o=")) ShellResult(0, "n=500\n$loop") else ShellResult(0, "") }
        assertEquals(-1, AgentdSpool.exec("pm list packages", out, 5_000, spool = true, call = inline::call).first.exitCode)
        assertEquals("rm -f $out", inline.calls.last())
        // Pieces that add up to another size: lost too.
        val pieces = FakeDaemon { cmd ->
            when {
                cmd.startsWith("__o=") -> ShellResult(0, "n=2000")
                cmd.startsWith("dd ") -> ShellResult(0, "package:a.b\n.")
                else -> ShellResult(0, "")
            }
        }
        assertEquals(-1, AgentdSpool.exec("pm list packages", out, 5_000, spool = true, call = pieces::call).first.exitCode)
        // The file's own text passes, with or without its final newline and with folded line ends.
        assertTrue(AgentdSpool.matches("package:a.b", 12) && AgentdSpool.matches("package:a.b\n", 12))
        assertTrue(AgentdSpool.matches("a\nb", 5)) // "a\r\nb" on the device
        assertFalse(AgentdSpool.matches(loop, 500))
    }

    @Test fun aDaemonFailureIsNotTakenForMissingWriteAccess() {
        val daemon = FakeDaemon { ShellResult(-1, "AYANEO root service: binder died") }
        val (r, spool) = AgentdSpool.exec("pm list packages", out, 5_000, spool = true, call = daemon::call)
        assertEquals(-1, r.exitCode)
        assertTrue(spool)
        assertEquals(1, daemon.calls.size) // not run a second time
    }

    @Test fun longOutputIsJoinedFromItsPieces() {
        val text = "package:a.b\n".repeat(150) // 1800 bytes: two pieces
        val daemon = FakeDaemon { cmd ->
            when {
                cmd.startsWith("__o=") -> ShellResult(0, "n=${text.length}")
                cmd.startsWith("dd ") -> {
                    val i = Regex("skip=(\\d+)").find(cmd)!!.groupValues[1].toInt()
                    ShellResult(0, text.drop(i * AgentdSpool.CHUNK).take(AgentdSpool.CHUNK) + ".")
                }
                else -> ShellResult(0, "")
            }
        }
        val (r, spool) = AgentdSpool.exec("pm list packages", out, 5_000, spool = true, call = daemon::call)
        assertEquals(text.removeSuffix("\n"), r.output)
        assertTrue(spool && r.ok)
        assertTrue(daemon.calls.last().startsWith("rm -f "))
    }

    @Test fun aLostPieceStillRemovesTheFile() {
        val daemon = FakeDaemon { cmd ->
            when {
                cmd.startsWith("__o=") -> ShellResult(0, "n=2000")
                cmd.startsWith("dd ") -> ShellResult(-1, "", timedOut = true)
                else -> ShellResult(0, "")
            }
        }
        val (r, _) = AgentdSpool.exec("pm list packages", out, 5_000, spool = true, call = daemon::call)
        assertEquals(-1, r.exitCode)
        assertEquals("rm -f $out", daemon.calls.last())
    }
}

