package com.brumeh.pocketnuts.optimize

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.brumeh.pocketnuts.PocketNutsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Replaces ReRun_Optimizations.sh: after a reboot, re-applies the items the user turned on that
 * are no longer applied. Needs a backend that works at boot (xsu or su); Shizuku is normally not
 * running yet at this point.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as PocketNutsApp
        val repo = app.optimizations
        if (!repo.reapplyAtBoot || repo.wanted.isEmpty()) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // goAsync allows ~10 s; stay under it.
                withTimeoutOrNull(9_000) {
                    if (app.shell.refresh().hasShell) {
                        val n = repo.reapplyWanted()
                        Log.i(TAG, "re-applied $n optimization(s) after boot")
                    } else {
                        Log.w(TAG, "no backend at boot, nothing re-applied")
                    }
                } ?: Log.w(TAG, "timed out re-applying optimizations")
            } catch (e: Exception) {
                Log.e(TAG, "re-apply failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "PocketNutsBoot"
    }
}
