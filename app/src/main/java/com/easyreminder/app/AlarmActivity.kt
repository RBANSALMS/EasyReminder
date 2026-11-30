package com.easyreminder.app

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import com.easyreminder.app.alarm.AlarmScheduler
import com.easyreminder.app.data.AppSettings
import com.easyreminder.app.data.ReminderDatabase
import com.easyreminder.app.data.RepeatMode
import com.easyreminder.app.ui.TextScale
import com.easyreminder.app.ui.spokenTime
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Full-screen alarm shown when a reminder fires. Appears over the lock
 * screen, turns the screen on, and rings the alarm ringtone loudly on
 * a loop until the big DISMISS button is pressed.
 */
class AlarmActivity : ComponentActivity() {

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var tts: TextToSpeech? = null
    private val speechHandler = Handler(Looper.getMainLooper())
    private var speechRunnable: Runnable? = null
    private var volume = START_VOLUME
    private val rampRunnable = object : Runnable {
        override fun run() {
            volume = (volume + VOLUME_STEP).coerceAtMost(1f)
            player?.setVolume(volume, volume)
            if (volume < 1f) speechHandler.postDelayed(this, 1_000)
        }
    }
    private var giveUpRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        showOverLockScreen()

        val reminderId = intent.getLongExtra(EXTRA_ID, -1L)
        val reminderText = intent.getStringExtra(EXTRA_TEXT).orEmpty().ifBlank { "Reminder" }
        val attempt = intent.getIntExtra(EXTRA_ATTEMPT, 0)
        val missedAt = intent.getLongExtra(EXTRA_MISSED_AT, 0L)

        // The notification's channel already made a sound; take over with a looping ring.
        NotificationManagerCompat.from(this).cancel(reminderId.toInt())
        startRinging()
        startVibrating()
        startSpeaking(reminderText, missedAt)
        scheduleGiveUp(reminderId, reminderText, attempt, missedAt)

        val textScale = AppSettings(this).textScale
        setContent {
            AlarmScreen(
                reminderText = reminderText,
                missedAt = missedAt,
                textScale = textScale,
                onDismiss = { dismiss(reminderId) },
                onSnooze = { snooze(reminderId, reminderText) }
            )
        }
    }

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun startRinging() {
        val defaultUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val chosenUri = AppSettings(this).alarmToneUri
        // If the chosen sound was deleted or can't play, fall back to the default.
        for (uri in listOfNotNull(chosenUri, defaultUri).distinct()) {
            if (tryStartPlayer(uri)) return
        }
    }

    private fun tryStartPlayer(alarmUri: android.net.Uri): Boolean {
        return try {
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(this@AlarmActivity, alarmUri)
                isLooping = true
                setVolume(volume, volume)
                prepare()
                start()
            }
            speechHandler.postDelayed(rampRunnable, 1_000)
            true
        } catch (_: Exception) {
            player?.release()
            player = null
            false
        }
    }

    private fun startVibrating() {
        vibrator = if (Build.VERSION.SDK_INT >= 31) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator?.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0)
        )
    }

    /**
     * If nobody answers within [RING_MILLIS], go quiet and ring again in
     * [RERING_GAP_MILLIS], up to [MAX_RERINGS] more times.
     */
    private fun scheduleGiveUp(reminderId: Long, reminderText: String, attempt: Int, missedAt: Long) {
        val runnable = Runnable {
            stopAlerting()
            if (reminderId != -1L && attempt < MAX_RERINGS) {
                AlarmScheduler(applicationContext).scheduleSnooze(
                    reminderId, reminderText,
                    System.currentTimeMillis() + RERING_GAP_MILLIS,
                    attempt = attempt + 1,
                    missedAtMillis = missedAt
                )
            }
            finish()
        }
        giveUpRunnable = runnable
        speechHandler.postDelayed(runnable, RING_MILLIS)
    }

    private fun startSpeaking(reminderText: String, missedAt: Long) {
        tts = TextToSpeech(this) { status ->
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            val result = tts?.setLanguage(Locale.getDefault())
            if (result == TextToSpeech.LANG_MISSING_DATA ||
                result == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                return@TextToSpeech
            }
            // Repeats every 20s so the reminder is heard even if someone
            // arrives partway through the ring.
            speechRunnable = object : Runnable {
                override fun run() {
                    val params = Bundle().apply {
                        putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM)
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceAtLeast(0.6f))
                    }
                    val phrase = if (missedAt > 0) {
                        "You missed a reminder at ${spokenTime(localTime(missedAt))}. $reminderText"
                    } else {
                        "It's ${spokenTime(LocalTime.now())}. $reminderText"
                    }
                    tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, params, "reminder")
                    speechHandler.postDelayed(this, 20_000)
                }
            }
            speechHandler.post(speechRunnable!!)
        }
    }

    private fun dismiss(reminderId: Long) {
        stopAlerting()
        NotificationManagerCompat.from(this).cancel(reminderId.toInt())
        if (reminderId != -1L) {
            val dao = ReminderDatabase.get(applicationContext).reminderDao()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                // Repeating reminders were already advanced to their next
                // occurrence when the alarm fired; only one-time ones go away.
                val reminder = dao.byId(reminderId)
                if (reminder != null && reminder.repeat == RepeatMode.NONE) {
                    dao.deleteById(reminderId)
                }
            }
        }
        finish()
    }

    private fun snooze(reminderId: Long, reminderText: String) {
        stopAlerting()
        NotificationManagerCompat.from(this).cancel(reminderId.toInt())
        if (reminderId != -1L) {
            AlarmScheduler(applicationContext).scheduleSnooze(
                reminderId, reminderText, System.currentTimeMillis() + SNOOZE_MILLIS
            )
        }
        finish()
    }

    private fun stopAlerting() {
        player?.run {
            try {
                stop()
            } catch (_: Exception) {
            }
            release()
        }
        player = null
        vibrator?.cancel()
        vibrator = null
        speechRunnable?.let { speechHandler.removeCallbacks(it) }
        speechRunnable = null
        speechHandler.removeCallbacks(rampRunnable)
        giveUpRunnable?.let { speechHandler.removeCallbacks(it) }
        giveUpRunnable = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    override fun onDestroy() {
        stopAlerting()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ID = "extra_id"
        private const val EXTRA_TEXT = "extra_text"
        private const val EXTRA_ATTEMPT = "extra_attempt"
        private const val EXTRA_MISSED_AT = "extra_missed_at"
        private const val SNOOZE_MILLIS = 10L * 60 * 1000
        private const val RING_MILLIS = 2L * 60 * 1000
        private const val RERING_GAP_MILLIS = 3L * 60 * 1000
        private const val MAX_RERINGS = 3
        private const val START_VOLUME = 0.2f
        private const val VOLUME_STEP = 0.04f // full volume after ~20 seconds

        fun createIntent(
            context: Context,
            reminderId: Long,
            text: String,
            attempt: Int = 0,
            missedAt: Long = 0L
        ): Intent =
            Intent(context, AlarmActivity::class.java).apply {
                putExtra(EXTRA_ID, reminderId)
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_ATTEMPT, attempt)
                putExtra(EXTRA_MISSED_AT, missedAt)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
    }
}

@Composable
private fun AlarmScreen(
    reminderText: String,
    missedAt: Long,
    textScale: Float,
    onDismiss: () -> Unit,
    onSnooze: () -> Unit
) {
    MaterialTheme { TextScale(textScale) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0D2B5B))
                .safeDrawingPadding()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly
        ) {
            Icon(
                imageVector = Icons.Filled.Notifications,
                contentDescription = null,
                tint = Color(0xFFFFC107),
                modifier = Modifier.size(110.dp)
            )

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (missedAt > 0) {
                        "You missed (" + localTime(missedAt).format(DateTimeFormatter.ofPattern("h:mm a")) + "):"
                    } else {
                        LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a"))
                    },
                    color = if (missedAt > 0) Color(0xFFFFC107) else Color(0xFF9DBCE8),
                    fontSize = 30.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = reminderText,
                    color = Color.White,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    lineHeight = 50.sp
                )
            }

            Column {
            Button(
                onClick = onSnooze,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF1565C0),
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = "SNOOZE 10 MIN",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFFD32F2F),
                    contentColor = Color.White
                )
            ) {
                Text(
                    text = "DISMISS",
                    fontSize = 32.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            }
        }
    }
} }

private fun localTime(millis: Long): LocalTime =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalTime()
