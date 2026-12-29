package com.brumeh.pocketnuts.screens

import android.content.Context
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.tdp.Watchdog
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Nothing is written before the watchdogs of the last process have finished, whatever comes first at the start. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], shadows = [FakeShell::class], instrumentedPackages = ["com.brumeh.pocketnuts.shell"])
class LeftoversTest {
    private val app = RuntimeEnvironment.getApplication() as PocketNutsApp

    @After fun clear() { FakeShell.leftovers = 0 }

    /** [first] while an old watchdog is at work for two looks: [write] comes only after it is gone. */
    private fun waits(write: String, first: suspend () -> Unit) {
        FakeShell.on = true
        FakeShell.commands.clear()
        FakeShell.leftovers = 2
        kotlinx.coroutines.runBlocking { first() }
        val ran = FakeShell.commands.toList()
        val gone = ran.withIndex().filter { Watchdog.LOOKED in it.value }.getOrNull(2)?.index ?: -1
        val wrote = ran.indexOfFirst { write in it && Watchdog.LOOKED !in it }
        assertTrue("$ran", gone >= 0 && wrote > gone)
    }

    @Test fun theScreenOffLetsGoOfTheFanAfterThem() {
        shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = "com.ayaneo.gamewindow"
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.ayaneo.gamewindow"; enabled = true }
        })
        app.getSharedPreferences("tdp", Context.MODE_PRIVATE).edit().putString("fan_state", """{"baseline":"10,50","written":"20,60"}""").commit()
        waits("printf '%s' '10,50'") { app.tdp.pause() }
    }

    @Test fun aStaleRefreshRateGoesBackAfterThem() {
        app.getSharedPreferences("tdp", Context.MODE_PRIVATE).edit().putString("refresh_original", "120|60|90").commit()
        waits("settings put system peak_refresh_rate 120") { app.tdp.releaseStaleRefresh() }
    }
}
