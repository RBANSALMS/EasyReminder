package com.easyreminder.app

import android.content.ContentUris
import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Our own list of the phone's built-in sounds (alarms first, then ringtones).
 *
 * Android's ACTION_RINGTONE_PICKER is replaced by some manufacturers (Realme/Oppo,
 * Xiaomi…) with a file browser that never shows the system tones, so we read them
 * from RingtoneManager ourselves. Tapping a sound previews it; "From my files…"
 * still lets the user pick any audio file.
 *
 * [current] null = the phone's default alarm. [onPick] gets null for that too.
 */
@Composable
fun SoundPickerDialog(
    current: Uri?,
    onPick: (Uri?) -> Unit,
    onFromFiles: () -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    val sections by produceState<List<Pair<String, List<SoundOption>>>?>(null) {
        value = withContext(Dispatchers.IO) { loadSections(context.applicationContext) }
    }
    var selected by remember { mutableStateOf(current) }
    val preview = remember { TonePreview(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { preview.stop() } }

    fun choose(uri: Uri?) {
        selected = uri
        preview.play(uri)
    }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Choose Alarm Sound", fontSize = 26.sp) },
        text = {
            Column {
                Text(
                    "Tap a sound to hear it.",
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item {
                        SoundRow("Phone's default alarm", selected == null) { choose(null) }
                    }
                    val loaded = sections
                    if (loaded == null) {
                        item { Text("Loading sounds…", fontSize = 19.sp, modifier = Modifier.padding(12.dp)) }
                    } else {
                        loaded.forEach { (header, sounds) ->
                            item {
                                Text(
                                    header,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 14.dp, bottom = 4.dp)
                                )
                            }
                            items(sounds, key = { it.uri.toString() }) { sound ->
                                SoundRow(sound.title, selected == sound.uri) { choose(sound.uri) }
                            }
                        }
                    }
                    item {
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = {
                                preview.stop()
                                onFromFiles()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("📁 From my files…", fontSize = 19.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onPick(selected) }, shape = RoundedCornerShape(14.dp)) {
                Text("Use This Sound", fontSize = 20.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel", fontSize = 20.sp) }
        }
    )
}

@Composable
private fun SoundRow(title: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 20.sp, modifier = Modifier.weight(1f))
    }
}

private data class SoundOption(val title: String, val uri: Uri)

private fun loadSections(context: Context): List<Pair<String, List<SoundOption>>> {
    val alarms = loadSounds(context, RingtoneManager.TYPE_ALARM)
    val alarmUris = alarms.map { it.uri }.toSet()
    val ringtones = loadSounds(context, RingtoneManager.TYPE_RINGTONE).filter { it.uri !in alarmUris }
    return listOf("Alarm sounds" to alarms, "Ringtones" to ringtones).filter { it.second.isNotEmpty() }
}

private fun loadSounds(context: Context, type: Int): List<SoundOption> = runCatching {
    val manager = RingtoneManager(context).apply { setType(type) }
    val cursor = manager.cursor
    val list = ArrayList<SoundOption>()
    try {
        while (cursor.moveToNext()) {
            val title = cursor.getString(RingtoneManager.TITLE_COLUMN_INDEX) ?: continue
            val base = cursor.getString(RingtoneManager.URI_COLUMN_INDEX) ?: continue
            val id = cursor.getLong(RingtoneManager.ID_COLUMN_INDEX)
            list += SoundOption(title, ContentUris.withAppendedId(Uri.parse(base), id))
        }
    } finally {
        cursor.close()
    }
    list.distinctBy { it.uri }.sortedBy { it.title.lowercase() }
}.getOrDefault(emptyList())

/** Plays one sound at a time on the alarm volume, so the preview matches the real ring. */
private class TonePreview(private val context: Context) {
    private var ringtone: Ringtone? = null

    fun play(uri: Uri?) {
        stop()
        val target = uri ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: return
        ringtone = runCatching {
            RingtoneManager.getRingtone(context, target)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                play()
            }
        }.getOrNull()
    }

    fun stop() {
        runCatching { ringtone?.stop() }
        ringtone = null
    }
}
