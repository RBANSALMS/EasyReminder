package com.easyreminder.app.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.easyreminder.app.AlarmActivity
import com.easyreminder.app.R
import com.easyreminder.app.data.ReminderDatabase
import com.easyreminder.app.data.RepeatMode
import com.easyreminder.app.data.nextOccurrence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
        val fallbackText = intent.getStringExtra(EXTRA_REMINDER_TEXT).orEmpty()
            .ifBlank { "Reminder" }
        if (reminderId == -1L) return
        val isSnooze = intent.getBooleanExtra(EXTRA_SNOOZE, false)
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)
        val missedAt = intent.getLongExtra(EXTRA_MISSED_AT, 0L)

        createChannel(context)

        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = ReminderDatabase.get(appContext).reminderDao()
                val reminder = dao.byId(reminderId)
                // Reminder was deleted while snoozed.
                if (isSnooze && reminder == null) return@launch
                postNotification(appContext, reminderId, reminder?.text ?: fallbackText, attempt, missedAt)

                // A repeating reminder immediately arms its next occurrence, so it
                // keeps working even if this one is never dismissed.
                // A snooze re-ring must not advance it again (that would skip an occurrence).
                if (!isSnooze && reminder != null && reminder.repeat != RepeatMode.NONE) {
                    val next = reminder.copy(
                        timeMillis = nextOccurrence(
                            reminder.timeMillis, reminder.repeat, System.currentTimeMillis()
                        )
                    )
                    dao.update(next)
                    AlarmScheduler(appContext).schedule(next)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postNotification(
        context: Context,
        reminderId: Long,
        text: String,
        attempt: Int,
        missedAt: Long
    ) {
        val fullScreenIntent = PendingIntent.getActivity(
            context,
            reminderId.toInt(),
            AlarmActivity.createIntent(context, reminderId, text, attempt, missedAt),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_bell)
            .setContentTitle("Reminder")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreenIntent, true)
            .setContentIntent(fullScreenIntent)
            .setOngoing(true)
            .setAutoCancel(false)
            .build()

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < 33
        ) {
            NotificationManagerCompat.from(context).notify(reminderId.toInt(), notification)
        }
    }

    private fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Reminder alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Rings loudly when a reminder is due"
            setSound(
                alarmSound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 600, 800, 600)
            enableLights(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "easy_reminder_alarms"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
        const val EXTRA_REMINDER_TEXT = "extra_reminder_text"
        const val EXTRA_SNOOZE = "extra_snooze"
        const val EXTRA_ATTEMPT = "extra_attempt"
        const val EXTRA_MISSED_AT = "extra_missed_at"
    }
}
