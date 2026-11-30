package com.easyreminder.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.easyreminder.app.MainActivity
import com.easyreminder.app.data.Reminder

class AlarmScheduler(private val context: Context) {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun schedule(reminder: Reminder) {
        val operation = alarmPendingIntent(reminder.id, reminder.text)
        val canExact = Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            // setAlarmClock fires exactly on time and wakes the device even in Doze mode.
            val showApp = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(reminder.timeMillis, showApp),
                operation
            )
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                reminder.timeMillis,
                operation
            )
        }
    }

    /**
     * A one-off re-ring that doesn't touch the reminder's regular schedule. Used for
     * Snooze, for re-ringing an unanswered alarm ([attempt] > 0), and for alarms missed
     * while the phone was off ([missedAtMillis] > 0).
     */
    fun scheduleSnooze(
        reminderId: Long,
        text: String,
        atMillis: Long,
        attempt: Int = 0,
        missedAtMillis: Long = 0L
    ) {
        val operation = alarmPendingIntent(reminderId, text, snooze = true, attempt, missedAtMillis)
        val canExact = Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()
        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, operation)
        }
    }

    fun cancel(reminderId: Long) {
        alarmManager.cancel(alarmPendingIntent(reminderId, ""))
        alarmManager.cancel(alarmPendingIntent(reminderId, "", snooze = true))
    }

    private fun alarmPendingIntent(
        reminderId: Long,
        text: String,
        snooze: Boolean = false,
        attempt: Int = 0,
        missedAtMillis: Long = 0L
    ): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(AlarmReceiver.EXTRA_REMINDER_ID, reminderId)
            putExtra(AlarmReceiver.EXTRA_REMINDER_TEXT, text)
            putExtra(AlarmReceiver.EXTRA_SNOOZE, snooze)
            putExtra(AlarmReceiver.EXTRA_ATTEMPT, attempt)
            putExtra(AlarmReceiver.EXTRA_MISSED_AT, missedAtMillis)
        }
        // Separate request code so a snooze never replaces the next regular occurrence.
        return PendingIntent.getBroadcast(
            context,
            if (snooze) reminderId.toInt() + SNOOZE_REQUEST_OFFSET else reminderId.toInt(),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private companion object {
        const val SNOOZE_REQUEST_OFFSET = 1_000_000
    }
}
