package com.easyreminder.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.easyreminder.app.data.ReminderDatabase
import com.easyreminder.app.data.RepeatMode
import com.easyreminder.app.data.nextOccurrence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Re-schedules all upcoming reminders after the phone restarts,
 * because AlarmManager alarms do not survive a reboot.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val pendingResult = goAsync()
        val scheduler = AlarmScheduler(context.applicationContext)
        val dao = ReminderDatabase.get(context.applicationContext).reminderDao()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                dao.getAll().forEach { reminder ->
                    when {
                        reminder.timeMillis >= now -> scheduler.schedule(reminder)
                        // Repeating reminder missed while the phone was off:
                        // catch up to its next future occurrence.
                        reminder.repeat != RepeatMode.NONE -> {
                            val next = reminder.copy(
                                timeMillis = nextOccurrence(
                                    reminder.timeMillis, reminder.repeat, now
                                )
                            )
                            dao.update(next)
                            scheduler.schedule(next)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
