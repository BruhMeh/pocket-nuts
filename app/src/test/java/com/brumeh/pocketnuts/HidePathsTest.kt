package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.device.DeviceReport.Companion.hidePaths
import org.junit.Assert.assertEquals
import org.junit.Test

/** A report made public names no file or folder of the user's. Names here are made up. */
class HidePathsTest {
    private val head = "12-22 14:05:31.000 E/AndroidRuntime( 1234): java.lang.IllegalStateException: "

    @Test fun aNameWithSpacesBracketsAndQuotesIsHiddenWhole() {
        assertEquals(
            "${head}cat: /storage/emulated/0/…: No such file or directory",
            hidePaths("${head}cat: /storage/emulated/0/Kid's Stuff/ROMs/gba/Example Quest (USA, Europe) [!].zip: No such file or directory"),
        )
    }

    @Test fun twoPathsInOneLineAndACardId() {
        assertEquals(
            "${head}mv: /storage/emulated/0/…: /storage/<card>/…: No space left on device",
            hidePaths("${head}mv: /storage/emulated/0/Download/Sample Game - Part 2 (USA).3ds: /storage/1A2B-3C4D/ROMs/n3ds/Sample Game - Part 2 (USA).3ds: No space left on device"),
        )
        // A card's volume alone, and the same under /mnt/media_rw and /sdcard.
        assertEquals("volume /storage/<card> is full", hidePaths("volume /storage/1A2B-3C4D is full"))
        assertEquals("/mnt/media_rw/<card>/…", hidePaths("/mnt/media_rw/1A2B-3C4D/My Things/x.zip"))
        assertEquals("cp /sdcard/…", hidePaths("cp /sdcard/Pictures/someone.png /data/local/tmp"))
    }

    @Test fun anAppsDataFolderStaysWhatFollowsGoes() {
        assertEquals(
            "could not keep /storage/emulated/0/Android/data/org.example.emu/…",
            hidePaths("could not keep /storage/emulated/0/Android/data/org.example.emu/files/SAVES/slot 1.sav"),
        )
        assertEquals("/data/media/0/Android/obb/org.example.emu", hidePaths("/data/media/0/Android/obb/org.example.emu"))
    }

    @Test fun aFolderGrantUriKeepsOnlyItsVolume() {
        assertEquals(
            "no grant for content://com.android.externalstorage.documents/tree/primary%3A… (emulator)",
            hidePaths("no grant for content://com.android.externalstorage.documents/tree/primary%3AROMs%2FMy%20Games/document/primary%3AROMs (emulator)"),
        )
        assertEquals(
            "content://com.android.externalstorage.documents/tree/<card>%3A…",
            hidePaths("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AROMs"),
        )
    }

    @Test fun otherUsersAndTheFuseViewsAreHiddenToo() {
        // A second user or a work profile, and the same storage as FUSE and the kernel show it.
        assertEquals("open /storage/emulated/10/…", hidePaths("open /storage/emulated/10/Games/Secret Title.zip"))
        assertEquals("/data/media/10/…", hidePaths("/data/media/10/Secret/a.zip"))
        assertEquals("fuse: /mnt/user/0/emulated/0/…", hidePaths("fuse: /mnt/user/0/emulated/0/Download/Secret Title.zip"))
        assertEquals("/mnt/pass_through/0/emulated/0/…", hidePaths("/mnt/pass_through/0/emulated/0/Download/Secret Title.zip"))
        assertEquals("/mnt/runtime/write/emulated/0/…", hidePaths("/mnt/runtime/write/emulated/0/Download/Secret Title.zip"))
    }

    @Test fun aCardUnderTheFuseViewsIsHiddenLikeUnderStorage() {
        assertEquals("open /mnt/user/0/<card>/…", hidePaths("open /mnt/user/0/1A2B-3C4D/ROMs/Secret Title.zip"))
        assertEquals("/mnt/pass_through/0/<card>/…: denied", hidePaths("/mnt/pass_through/0/1A2B-3C4D/My Games/x.iso: denied"))
        assertEquals("/mnt/runtime/write/<card>/…", hidePaths("/mnt/runtime/write/1A2B-3C4D/Secret/a b.zip"))
        assertEquals("/mnt/installer/0/<card>/…", hidePaths("/mnt/installer/0/1A2B-3C4D/Secret.apk"))
        assertEquals("/mnt/androidwritable/0/<card>/Android/data/org.example.emu/…", hidePaths("/mnt/androidwritable/0/1A2B-3C4D/Android/data/org.example.emu/files/save 1.sav"))
        // The volume alone, and internal storage under the same views stays as it was.
        assertEquals("volume /mnt/user/0/<card> is full", hidePaths("volume /mnt/user/0/1A2B-3C4D is full"))
        assertEquals("/mnt/user/0/emulated/0/…", hidePaths("/mnt/user/0/emulated/0/Download/Secret Title.zip"))
        assertEquals("/mnt/user/0/self/primary", hidePaths("/mnt/user/0/self/primary"))
        // Internal storage by its self/primary link under the views: names after it go.
        assertEquals("/mnt/user/0/self/primary/…", hidePaths("/mnt/user/0/self/primary/Download/Secret Title.zip"))
        assertEquals("/mnt/runtime/write/self/primary/…", hidePaths("/mnt/runtime/write/self/primary/Secret/a.zip"))
        // The cases Pocket Bolts tests for the same fix.
        assertEquals("fuse: /mnt/user/0/<card>/…", hidePaths("fuse: /mnt/user/0/1A2B-3C4D/ROMs/Secret Title.zip"))
        assertEquals("/mnt/pass_through/0/<card>/…", hidePaths("/mnt/pass_through/0/1A2B-3C4D/ROMs/Secret Title.zip"))
        assertEquals("/mnt/runtime/write/<card>/…", hidePaths("/mnt/runtime/write/1A2B-3C4D/ROMs/Secret Title.zip"))
        assertEquals("/mnt/vendor/persist/data", hidePaths("/mnt/vendor/persist/data"))
        // Other /mnt trees are not storage: untouched.
        assertEquals("/mnt/vendor/persist/data/x.bin", hidePaths("/mnt/vendor/persist/data/x.bin"))
    }

    @Test fun aLineWithNoUserPathIsUnchanged() {
        val line = "${head}HTTP 503 for https://api.github.com/repos/example/example/releases/latest (/data/data/com.brumeh.pocketnuts/cache)"
        assertEquals(line, hidePaths(line))
        assertEquals("mkdir /storage/emulated/0", hidePaths("mkdir /storage/emulated/0"))
        assertEquals("/sys/class/power_supply/battery/online exists=yes", hidePaths("/sys/class/power_supply/battery/online exists=yes"))
    }
}
