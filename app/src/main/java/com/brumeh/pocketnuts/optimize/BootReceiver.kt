package com.brumeh.pocketnuts.optimize

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.brumeh.pocketnuts.PocketNutsApp
import com.brumeh.pocketnuts.tdp.TdpService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * After an update of Pocket Nuts, starts the service again (and reopens the app if the update was
 * started from it). After a reboot, also re-applies the items the user turned on that are no longer applied. Needs a backend that works at boot (xsu or su); Shizuku is normally not
 * running yet at this point.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val replaced = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && !replaced) return
        val app = context.applicationContext as PocketNutsApp
        // Android only lets a background app start a foreground service from these broadcasts;
        // the try in PocketNutsApp.onCreate is refused when the process started earlier.
        if (app.tdp.settings.value.serviceNeeded) runCatching { TdpService.start(context) }
        if (replaced) {
            if (!app.updater.onReplaced()) return
            // The shell may take a moment in this fresh process: goAsync allows ~10 s.
            val pending = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    withTimeoutOrNull(9_000) { app.updater.reopen() }
                } finally {
                    pending.finish()
                }
            }
            return
        }
        val repo = app.optimizations
        if (!repo.reapplyAtBoot || !repo.hasBootWork) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // goAsync allows ~10 s; stay under it.
                withTimeoutOrNull(9_000) {
                    if (app.shell.refresh().hasShell) {
                        val n = repo.reapplyOncePerBoot()
                        Log.i(TAG, "re-applied $n optimization(s) after boot")
                    } else {
                        Log.w(TAG, "no backend at boot yet: trying again shortly")
                        BootRetryJob.schedule(context, 0)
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
