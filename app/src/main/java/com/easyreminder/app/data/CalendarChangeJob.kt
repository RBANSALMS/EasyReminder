package com.easyreminder.app.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.provider.CalendarContract
import com.easyreminder.app.alarm.AlarmScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Event-based calendar → app sync. Android wakes this job whenever the phone's
 * calendar data changes (e.g. Google Calendar downloaded an edit made on the web),
 * even if the app isn't running. Content-trigger jobs fire once, so each run
 * re-arms itself.
 */
class CalendarChangeJob : JobService() {

    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.IO).launch {
            try {
                CalendarSync(applicationContext).syncAll(
                    ReminderDatabase.get(applicationContext).reminderDao(),
                    AlarmScheduler(applicationContext)
                )
            } finally {
                schedule(applicationContext)
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        schedule(applicationContext)
        return false
    }

    companion object {
        private const val JOB_ID = 4201

        /** Arms (or disarms, if sync is off) the "calendar changed" trigger. */
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!CalendarSync(context).isActive()) {
                jobs.cancel(JOB_ID)
                return
            }
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, CalendarChangeJob::class.java))
                .addTriggerContentUri(
                    JobInfo.TriggerContentUri(
                        CalendarContract.Events.CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS
                    )
                )
                // Let a burst of changes settle, but never wait long.
                .setTriggerContentUpdateDelay(2_000)
                .setTriggerContentMaxDelay(10_000)
                .build()
            jobs.schedule(job)
        }
    }
}
