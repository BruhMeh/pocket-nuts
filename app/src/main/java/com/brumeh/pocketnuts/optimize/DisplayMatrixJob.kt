package com.brumeh.pocketnuts.optimize

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.brumeh.pocketnuts.PocketNutsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Night Light, Extra dim, color inversion and correction replace the whole display matrix, so a
 * black level or contrast was gone until Tweaks › Display was opened again. This job wakes when their settings change, after the
 * system's ~3 s fade, and puts ours back composed with the tint. No running service needed; a
 * content-triggered job fires once, so it schedules itself again.
 */
class DisplayMatrixJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as PocketNutsApp
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                if (app.shell.refresh().hasRoot) app.optimizations.reapplyColorMatrix()
            } finally {
                jobFinished(params, false)
                schedule(this@DisplayMatrixJob)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1015

        /** Watches the settings while a black level or contrast is set; cancels itself at stock, and where the system's matrix never reaches the panel. */
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            val app = context.applicationContext as PocketNutsApp
            if (!app.optimizations.ownsMatrix || app.optimizations.panelRoute) return jobs.cancel(ID)
            val job = JobInfo.Builder(ID, ComponentName(context, DisplayMatrixJob::class.java)).apply {
                DisplayState.MATRIX_KEYS.forEach { addTriggerContentUri(JobInfo.TriggerContentUri(Settings.Secure.getUriFor(it), 0)) }
                // After the system's fade, which writes the matrix for 3 s.
                setTriggerContentUpdateDelay(4_000)
                setTriggerContentMaxDelay(10_000)
            }.build()
            runCatching { jobs.schedule(job) }
        }
    }
}
