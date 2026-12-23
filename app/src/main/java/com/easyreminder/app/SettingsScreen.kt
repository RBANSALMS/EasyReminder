package com.easyreminder.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.PackageInfoCompat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun SettingsScreen(viewModel: ReminderViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val toneUri by viewModel.alarmTone.collectAsState()
    val calendarOn by viewModel.calendarSync.collectAsState()
    val message by viewModel.syncMessage.collectAsState()
    val account by viewModel.calendarAccount.collectAsState()
    val accountChoices by viewModel.accountChoices.collectAsState()
    val textScale by viewModel.textScale.collectAsState()
    val problem by viewModel.syncProblem.collectAsState()
    val syncing by viewModel.syncing.collectAsState()
    val version = remember {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val installed = Instant.ofEpochMilli(info.lastUpdateTime).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH))
        "Version ${info.versionName} (build ${PackageInfoCompat.getLongVersionCode(info)})" to
            "Installed $installed"
    }

    val toneName = remember(toneUri) { describeTone(context, toneUri) }
    var showSoundPicker by remember { mutableStateOf(false) }

    // "From my files…": keep read access so the alarm can still play it after a reboot.
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.setAlarmTone(uri)
        }
    }

    val calendarPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (granted.values.all { it }) {
            viewModel.chooseCalendarAccount()
        } else {
            viewModel.showMessage("Calendar permission is needed to use Google Calendar.")
        }
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = "Settings",
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(24.dp))

            SettingsCard(title = "Text Size") {
                TEXT_SIZES.forEach { (label, scale) ->
                    val selected = textScale == scale
                    val onClick = { viewModel.setTextScale(scale) }
                    val modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .padding(vertical = 4.dp)
                    if (selected) {
                        Button(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(14.dp)) {
                            Text("$label ✓", fontSize = 22.sp)
                        }
                    } else {
                        OutlinedButton(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(14.dp)) {
                            Text(label, fontSize = 22.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            SettingsCard(title = "Alarm Sound") {
                Text(toneName, fontSize = 22.sp, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { showSoundPicker = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Change Sound", fontSize = 22.sp)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        // Id -1 = not a saved reminder: no re-ring, Snooze just closes it.
                        context.startActivity(
                            AlarmActivity.createIntent(context, -1L, "This is a test alarm")
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("🔔 Test Alarm", fontSize = 22.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Rings now so you can check the sound and volume. Tap Dismiss to stop it.",
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(20.dp))

            SettingsCard(title = "Google Calendar") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Show my reminders in Google Calendar",
                        fontSize = 20.sp,
                        lineHeight = 28.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = calendarOn,
                        onCheckedChange = { on ->
                            if (on) {
                                calendarPermission.launch(
                                    arrayOf(
                                        Manifest.permission.READ_CALENDAR,
                                        Manifest.permission.WRITE_CALENDAR
                                    )
                                )
                            } else {
                                viewModel.disableCalendarSync()
                            }
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Only this app will ring. On a new phone, turn this on to bring your reminders back.",
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (calendarOn) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        if (account != null) "Syncing to:" else "No Google account chosen yet.",
                        fontSize = 19.sp
                    )
                    account?.let {
                        Text(
                            it,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { viewModel.chooseCalendarAccount() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(if (account != null) "Change Account" else "Choose Account", fontSize = 22.sp)
                    }
                }
                if (calendarOn && account != null) {
                    problem?.let {
                        Spacer(Modifier.height(12.dp))
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3CD)),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "⚠️ $it",
                                    fontSize = 19.sp,
                                    lineHeight = 26.sp,
                                    color = Color(0xFF5C4400)
                                )
                                Spacer(Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = {
                                        context.startActivity(
                                            Intent(Settings.ACTION_SYNC_SETTINGS)
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 60.dp),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("Open Phone Account Settings", fontSize = 19.sp, color = Color(0xFF5C4400))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        enabled = !syncing,
                        onClick = { viewModel.syncNow() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(if (syncing) "Syncing…" else "Sync Now", fontSize = 22.sp)
                    }
                }
                message?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
                }
            }

            Spacer(Modifier.height(20.dp))
            SettingsCard(title = "About") {
                Text(version.first, fontSize = 21.sp, fontWeight = FontWeight.Medium)
                Text(version.second, fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text("Made by $AUTHOR_NAME", fontSize = 19.sp)
                TextButton(
                    onClick = {
                        val email = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$AUTHOR_EMAIL"))
                            .putExtra(Intent.EXTRA_SUBJECT, "Easy Reminder")
                        try {
                            context.startActivity(email)
                        } catch (_: ActivityNotFoundException) {
                        }
                    },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Text("✉️ $AUTHOR_EMAIL", fontSize = 19.sp)
                }
            }

            Spacer(Modifier.height(24.dp))
            TextButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
            ) {
                Text("Back", fontSize = 24.sp)
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showSoundPicker) {
        SoundPickerDialog(
            current = toneUri,
            onPick = { picked ->
                showSoundPicker = false
                val default = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                viewModel.setAlarmTone(picked?.takeIf { it != default })
            },
            onFromFiles = {
                showSoundPicker = false
                fileLauncher.launch(arrayOf("audio/*"))
            },
            onCancel = { showSoundPicker = false }
        )
    }

    accountChoices?.let { choices ->
        AccountPickerDialog(
            accounts = choices,
            current = account,
            onPick = { viewModel.selectCalendarAccount(it) },
            onCancel = { viewModel.cancelAccountChoice() }
        )
    }
}

/** A friendly name for the chosen alarm sound (null = the phone's default). */
private fun describeTone(context: android.content.Context, toneUri: Uri?): String {
    if (toneUri == null) return "Default alarm"
    if (DocumentsContract.isDocumentUri(context, toneUri)) {
        runCatching {
            context.contentResolver.query(
                toneUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c -> if (c.moveToFirst()) return c.getString(0).substringBeforeLast('.') }
        }
    }
    return runCatching { RingtoneManager.getRingtone(context, toneUri)?.getTitle(context) }
        .getOrNull() ?: "Custom sound"
}

private const val AUTHOR_NAME = "Rajeev Bansal"
private const val AUTHOR_EMAIL = "rajivbnsl@gmail.com"

private val TEXT_SIZES = listOf("Normal" to 1f, "Large" to 1.15f, "Extra Large" to 1.3f)

@Composable
private fun AccountPickerDialog(
    accounts: List<String>,
    current: String?,
    onPick: (String) -> Unit,
    onCancel: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Which Google account?", fontSize = 26.sp) },
        text = {
            Column {
                Text(
                    "Your reminders will be saved in this account's Google Calendar.",
                    fontSize = 19.sp,
                    lineHeight = 26.sp
                )
                accounts.forEach { name ->
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = { onPick(name) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            if (name == current) "$name ✓" else name,
                            fontSize = 19.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancel) { Text("Cancel", fontSize = 22.sp) }
        }
    )
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}
