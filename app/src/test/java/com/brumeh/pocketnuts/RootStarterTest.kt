package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.shell.RootStarter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RootStarterTest {
    @Test fun scriptIsOneCommandLineSoAyaneoRootScriptCanRunIt() {
        val s = RootStarter.script("/data/app/moe.shizuku/lib/arm64/libshizuku.so")
        val lines = s.trimEnd().lines()
        assertEquals(2, lines.size)                       // one comment, one command
        assertTrue("comment first", lines[0].startsWith("#"))
        assertEquals("/data/app/moe.shizuku/lib/arm64/libshizuku.so", lines[1])
    }
}
