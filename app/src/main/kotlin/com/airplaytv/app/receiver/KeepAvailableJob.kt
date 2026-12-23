package com.airplaytv.app.receiver

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat

/** Looks in now and then, as a TV short of memory may close the receiver and not bring it back. */
class KeepAvailableJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        startReceiver(this) // changes nothing if it is already running
        return false
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val JOB_ID = 1
        private const val SOON_JOB_ID = 2
        private const val SOON_MS = 10_000L
        private const val PERIOD_MS = 15 * 60_000L // the shortest Android allows

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(JOB_ID) != null) return
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, KeepAvailableJob::class.java))
                .setPeriodic(PERIOD_MS).setPersisted(true).build()
            scheduler.schedule(job)
        }

        /** Kept by Android, so it happens even if this process is gone by then. */
        fun scheduleSoon(context: Context) {
            val job = JobInfo.Builder(SOON_JOB_ID, ComponentName(context, KeepAvailableJob::class.java))
                .setMinimumLatency(SOON_MS).setOverrideDeadline(2 * SOON_MS).build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        fun startReceiver(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, AirPlayReceiverService::class.java)) }
                .onFailure { Log.e("AirPlayControl", "could not start in the background", it) }
        }
    }
}
