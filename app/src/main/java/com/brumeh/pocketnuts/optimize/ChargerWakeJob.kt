package com.brumeh.pocketnuts.optimize

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log
import com.brumeh.pocketnuts.PocketNutsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * "No wake on the charger" is Android's theater mode, which the power button turns off each time it
 * wakes the device. This job wakes when that setting changes and turns it on again while the item is
 * wanted. No running service needed; a content-triggered job fires once, so it schedules itself again.
 */
class ChargerWakeJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext as PocketNutsApp
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { app.optimizations.rearmTheaterMode() }.onFailure { Log.w("PocketNutsOpt", "theater mode not turned on again", it) }
            // In place of jobFinished: a change during this run then reaches the next job.
            schedule(this@ChargerWakeJob)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1078

        /**
         * App start: a job already there stays, because it can be the one that started this process, and
         * scheduling over it cancels its run. Also turns the setting on if it went off with no job to see it.
         */
        fun onAppStart(app: PocketNutsApp) {
            if (!app.optimizations.wantsTheaterMode) return
            if (app.getSystemService(JobScheduler::class.java)?.getPendingJob(ID) == null) schedule(app)
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { app.optimizations.rearmTheaterMode() } }
        }

        /** Watches the setting while the item is wanted; cancels itself when it is not. */
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            val app = context.applicationContext as PocketNutsApp
            if (!app.optimizations.wantsTheaterMode) return jobs.cancel(ID)
            val uri = Settings.Global.getUriFor(OptimizationRepository.THEATER_MODE)
            val job = JobInfo.Builder(ID, ComponentName(context, ChargerWakeJob::class.java))
                .addTriggerContentUri(JobInfo.TriggerContentUri(uri, 0))
                .setTriggerContentUpdateDelay(1_000)
                .setTriggerContentMaxDelay(5_000)
                .build()
            runCatching { jobs.schedule(job) }
        }
    }
}
