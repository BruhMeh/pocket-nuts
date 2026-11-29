package com.brumeh.pocketnuts

import com.brumeh.pocketnuts.shell.ShizukuInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuInstallerTest {

    @Test fun picksTheReleaseApk() {
        // Shape of https://api.github.com/repos/RikkaApps/Shizuku/releases/latest (v13.6.0).
        val json = """
            {"tag_name":"v13.6.0","assets":[
              {"name":"shizuku-v13.6.0.r1086.2650830c-release.apk","size":2571773,
               "browser_download_url":"https://github.com/RikkaApps/Shizuku/releases/download/v13.6.0/shizuku-v13.6.0.r1086.2650830c-release.apk"}
            ]}
        """.trimIndent()
        assertEquals(
            "https://github.com/RikkaApps/Shizuku/releases/download/v13.6.0/shizuku-v13.6.0.r1086.2650830c-release.apk",
            ShizukuInstaller.pickApkAsset(json),
        )
    }

    @Test fun ignoresDebugBuildsAndForeignHosts() {
        val json = """
            {"assets":[
              {"name":"shizuku-debug.apk","browser_download_url":"https://github.com/x/debug.apk"},
              {"name":"notes.txt","browser_download_url":"https://github.com/x/notes.txt"},
              {"name":"shizuku-release.apk","browser_download_url":"https://evil.example/shizuku.apk"}
            ]}
        """.trimIndent()
        assertNull(ShizukuInstaller.pickApkAsset(json))
    }

    @Test fun pinnedCertificateIsASha256() {
        assertTrue(ShizukuInstaller.RIKKA_CERT_SHA256.matches(Regex("[0-9a-f]{64}")))
    }
}
