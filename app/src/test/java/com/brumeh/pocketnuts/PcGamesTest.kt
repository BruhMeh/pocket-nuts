package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.tdp.PcGames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PcGamesTest {
    // Captured on the Pocket ACE with The Knight Witch in DroidDeck (uid 10171), trimmed.
    private val ps = """
        exe|10171 124244 c:\windows\system32\steam.exe /root/.local/share/Steam/steamapps/common/The Knight Witch/TheKnightWitch.exe
        exe|10171  68060 C:\windows\system32\services.exe
        exe|10171 138504 C:\windows\system32\explorer.exe /desktop
        exe|10171 1205088 S:\steamapps\common\The Knight Witch\TheKnightWitch.exe
        exe|10171 109240 S:\steamapps\common\The Knight Witch\UnityCrashHandler64.exe --attach 332 553914368
        exe|10175 900000 Z:\home\xuser\games\Hades\Hades.exe
    """.trimIndent()

    @Test fun findsTheGameAmongWineProcesses() {
        assertEquals(PcGames.PcGame("TheKnightWitch.exe", "The Knight Witch"), PcGames.parse(ps, 10171))
    }

    @Test fun onlyTheAppInFrontCounts() {
        assertEquals("Hades.exe", PcGames.parse(ps, 10175)?.exe)
        assertNull(PcGames.parse(ps, 10999))
    }

    @Test fun wineAloneIsNotAGame() {
        // The emulator's own menus: only Wine's system processes and Steam run.
        val menus = ps.lines().filter { "windows" in it }.joinToString("\n")
        assertNull(PcGames.parse(menus, 10171))
    }

    @Test fun titlesComeFromTheSteamFolderOrTheFileName() {
        assertEquals("The Knight Witch", PcGames.title("""S:\steamapps\common\The Knight Witch\TheKnightWitch.exe"""))
        assertEquals("Hades", PcGames.title("""Z:\home\xuser\games\Hades\Hades.exe"""))
        assertEquals("Stray", PcGames.title("""C:\Games\Stray\Hk_project\Binaries\Win64\Stray-Win64-Shipping.exe"""))
    }

    @Test fun keysSplitBackIntoPackageAndGame() {
        val key = PcGames.key("com.droiddeck.launcher", PcGames.PcGame("TheKnightWitch.exe", "The Knight Witch"))
        assertEquals("com.droiddeck.launcher/TheKnightWitch.exe", key)
        assertEquals("com.droiddeck.launcher" to "TheKnightWitch.exe", PcGames.split(key))
        assertEquals("org.ppsspp.ppsspp" to null, PcGames.split("org.ppsspp.ppsspp"))
    }
}
