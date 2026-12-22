package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.update.AppUpdater
import com.brumeh.pocketnuts.update.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {
    @Test fun comparesVersionsByNumber() {
        assertTrue(AppUpdater.isNewer("0.6.0", "0.5.0"))
        assertTrue(AppUpdater.isNewer("v0.5.10", "0.5.9"))
        assertTrue(AppUpdater.isNewer("1.0", "0.9.9"))
        assertFalse(AppUpdater.isNewer("0.5.0", "0.5.0"))
        assertFalse(AppUpdater.isNewer("0.4.1", "0.5.0"))
        assertFalse(AppUpdater.isNewer("0.5.0", "0.5.0-debug"))
        assertFalse(AppUpdater.isNewer("nightly", "0.5.0"))
    }

    @Test fun readsTheLatestReleaseAndItsApk() {
        // Trimmed from the GitHub API for v0.5.0.
        val body = """
            {"tag_name":"v0.5.0","html_url":"https://github.com/BruhMeh/pocket-nuts/releases/tag/v0.5.0",
             "draft":false,"prerelease":false,"body":"…","assets":[
              {"name":"PocketNuts-0.5.0-release.apk","size":1,
               "browser_download_url":"https://github.com/BruhMeh/pocket-nuts/releases/download/v0.5.0/PocketNuts-0.5.0-release.apk"}]}
        """.trimIndent()
        assertEquals(
            Release(
                "0.5.0",
                "https://github.com/BruhMeh/pocket-nuts/releases/tag/v0.5.0",
                "https://github.com/BruhMeh/pocket-nuts/releases/download/v0.5.0/PocketNuts-0.5.0-release.apk",
            ),
            AppUpdater.parseLatest(body),
        )
    }

    @Test fun ignoresReleasesWithoutAnApkOrNotFinal() {
        assertNull(AppUpdater.parseLatest("""{"tag_name":"v0.6.0","html_url":"x","assets":[]}"""))
        assertNull(
            AppUpdater.parseLatest(
                """{"tag_name":"v0.6.0","html_url":"x","prerelease":true,"assets":[{"name":"a.apk","browser_download_url":"https://github.com/a.apk"}]}""",
            ),
        )
        // An APK hosted anywhere but GitHub is never downloaded.
        assertNull(
            AppUpdater.parseLatest(
                """{"tag_name":"v0.6.0","html_url":"x","assets":[{"name":"a.apk","browser_download_url":"https://example.com/a.apk"}]}""",
            ),
        )
    }

    @Test fun onlyASuccessfulInstallKeepsTheReopenMark() {
        // Success arrives just before the package-replaced broadcast, which reopens the app.
        assertTrue(AppUpdater.keepsReopen(android.content.pm.PackageInstaller.STATUS_SUCCESS))
        assertFalse(AppUpdater.keepsReopen(android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED))
        assertFalse(AppUpdater.keepsReopen(android.content.pm.PackageInstaller.STATUS_FAILURE))
        assertFalse(AppUpdater.keepsReopen(android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT))
    }

    @Test fun onlyTheVersionTheUpdateWasForReopensItself() {
        assertTrue(AppUpdater.reopens("0.9.12", "0.9.12"))
        assertTrue(AppUpdater.reopens("0.9.12", "0.9.12-debug"))
        // Mark left by an install that never finished, then another version sideloaded: no reopen.
        assertFalse(AppUpdater.reopens("0.9.12", "0.9.13"))
        assertFalse(AppUpdater.reopens("0.9.12", "0.9.11"))
        assertFalse(AppUpdater.reopens(null, "0.9.12"))
        // The update from 0.9.11, which set a plain flag: honoured (onReplaced clears it either way).
        assertTrue(AppUpdater.reopens(null, "0.9.12", oldFlag = true))
    }

    @Test fun reopensTheFirstWayAndroidAllows() {
        val way = AppUpdater.Companion::reopenWay
        // "Display over other apps" allowed: our own start works from the background (as on the PAM).
        assertEquals(AppUpdater.Companion.Reopen.OVERLAY, way(true, true, true))
        // Not allowed (Pocket S, Android 13): root's or Shizuku's am start.
        assertEquals(AppUpdater.Companion.Reopen.SHELL, way(false, true, true))
        // Neither: a notification to tap, if notifications are allowed; else nothing.
        assertEquals(AppUpdater.Companion.Reopen.NOTIFY, way(false, false, true))
        assertEquals(AppUpdater.Companion.Reopen.NONE, way(false, false, false))
    }
}
