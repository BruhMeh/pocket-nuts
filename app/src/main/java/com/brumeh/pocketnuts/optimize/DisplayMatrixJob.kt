package com.brumeh.pocketnuts.optimize

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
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
 * content-triggered job fires once, so it schedules itself again. A Night Light we draw is tried again a few times when
 * it did not reach the panel.
 */
class DisplayMatrixJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as PocketNutsApp
        val attempt = params.extras.getInt(KEY_ATTEMPT)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val o = app.optimizations
            var ok = false
            try {
                if (app.shell.refresh().hasRoot) ok = if (o.panelNightLight) o.restoreMatrixOnStart() else { o.reapplyColorMatrix(); true }
            } finally {
                if (o.panelRoute) {
                    if (!ok) retry(this@DisplayMatrixJob, attempt + 1)
                    // Before the end: changes seen while this ran go over to the next one. A retry leaves the watch alone.
                    if (attempt == 0) schedule(this@DisplayMatrixJob)
                    jobFinished(params, false)
                } else {
                    jobFinished(params, false)
                    schedule(this@DisplayMatrixJob)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1015
        private const val RETRY_ID = 1016
        private const val KEY_ATTEMPT = "attempt"

        /** Wait before each new try. */
        private val DELAYS_MS = longArrayOf(5_000, 30_000, 120_000)

        /** One is waiting or running: the list has started jobs too, by its documentation; [JobScheduler.getPendingJob]'s does not say. */
        fun retrying(context: Context): Boolean =
            context.getSystemService(JobScheduler::class.java)?.allPendingJobs.orEmpty().any { it.id == RETRY_ID }

        /** Only for a Night Light we draw, which nothing else puts on the panel; [attempt] from 1. */
        fun retry(context: Context, attempt: Int) {
            val o = (context.applicationContext as PocketNutsApp).optimizations
            val delay = DELAYS_MS.getOrNull(attempt - 1) ?: return
            if (!o.panelNightLight || o.panelBlocked.value) return
            val job = JobInfo.Builder(RETRY_ID, ComponentName(context, DisplayMatrixJob::class.java))
                .setMinimumLatency(delay)
                .setOverrideDeadline(delay + 5_000)
                .setExtras(PersistableBundle().apply { putInt(KEY_ATTEMPT, attempt) })
                .build()
            runCatching { context.getSystemService(JobScheduler::class.java)?.schedule(job) }
        }

        /** Watches the settings while a black level or contrast is set, and always for a Night Light we draw; cancels itself at stock, and where the system's matrix never reaches the panel. */
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            val app = context.applicationContext as PocketNutsApp
            if (!app.optimizations.ownsMatrix || (app.optimizations.panelRoute && !app.optimizations.panelNightLight)) return jobs.cancel(ID)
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
