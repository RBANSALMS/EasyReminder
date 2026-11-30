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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        showOverLockScreen()

        val reminderId = intent.getLongExtra(EXTRA_ID, -1L)
        val reminderText = intent.getStringExtra(EXTRA_TEXT).orEmpty().ifBlank { "Reminder" }

        // The notification's channel already made a sound; take over with a looping ring.
        NotificationManagerCompat.from(this).cancel(reminderId.toInt())
        startRinging()
        startVibrating()
        startSpeaking(reminderText)

        setContent {
            AlarmScreen(
                reminderText = reminderText,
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
                prepare()
                start()
            }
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

    private fun startSpeaking(reminderText: String) {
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
                    }
                    tts?.speak(reminderText, TextToSpeech.QUEUE_FLUSH, params, "reminder")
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
        private const val SNOOZE_MILLIS = 10L * 60 * 1000

        fun createIntent(context: Context, reminderId: Long, text: String): Intent =
            Intent(context, AlarmActivity::class.java).apply {
                putExtra(EXTRA_ID, reminderId)
                putExtra(EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
    }
}

@Composable
private fun AlarmScreen(reminderText: String, onDismiss: () -> Unit, onSnooze: () -> Unit) {
    MaterialTheme {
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
                    text = LocalTime.now().format(DateTimeFormatter.ofPattern("h:mm a")),
                    color = Color(0xFF9DBCE8),
                    fontSize = 30.sp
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
}
