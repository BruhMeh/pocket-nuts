package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.shell.AgentdShell
import com.brumeh.pocketnuts.shell.AgentdSpool
import com.brumeh.pocketnuts.shell.CommandWrapper
import org.junit.Assert.assertEquals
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
}
