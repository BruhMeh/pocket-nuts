package com.brumeh.pocketnuts.optimize

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.util.Log
import com.brumeh.pocketnuts.PocketNutsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Re-applies at boot when the backend was not usable yet at BOOT_COMPLETED: some firmware only lets
 * apps use xsu a few seconds after unlock. Tries again for about two minutes, then leaves it to the
 * first time the app is opened with access.
 */
class BootRetryJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as PocketNutsApp
        val attempt = params.extras.getInt(KEY_ATTEMPT)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var next = false
            try {
                if (app.shell.refresh().hasShell) {
                    Log.i(TAG, "re-applied ${app.optimizations.reapplyOncePerBoot()} optimization(s), try ${attempt + 1}")
                } else {
                    next = true
                }
            } catch (e: Exception) {
                Log.e(TAG, "re-apply failed", e)
            } finally {
                jobFinished(params, false)
                if (next && !schedule(this@BootRetryJob, attempt + 1)) Log.w(TAG, "no backend after boot: re-applied when the app first has access")
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val TAG = "PocketNutsBoot"
        private const val ID = 1067
        private const val KEY_ATTEMPT = "attempt"

        /** Wait before each try; about two minutes in all. */
        private val DELAYS_MS = longArrayOf(3_000, 5_000, 10_000, 15_000, 30_000, 60_000)

        fun delayFor(attempt: Int): Long? = DELAYS_MS.getOrNull(attempt)

        /** False when the tries are used up. */
        fun schedule(context: Context, attempt: Int): Boolean {
            val delay = delayFor(attempt) ?: return false
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return false
            val job = JobInfo.Builder(ID, ComponentName(context, BootRetryJob::class.java))
                .setMinimumLatency(delay)
                .setOverrideDeadline(delay + 5_000)
                .setExtras(PersistableBundle().apply { putInt(KEY_ATTEMPT, attempt) })
                .build()
            return runCatching { jobs.schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)
        }
    }
}
