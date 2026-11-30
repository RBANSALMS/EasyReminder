package com.easyreminder.app

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.easyreminder.app.data.Reminder
import com.easyreminder.app.data.RepeatMode
import com.easyreminder.app.ui.EasyReminderTheme
import com.easyreminder.app.ui.formatDate
import com.easyreminder.app.ui.formatReminderTime
import com.easyreminder.app.ui.formatTime
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

class MainActivity : ComponentActivity() {

    private val viewModel: ReminderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EasyReminderTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    EasyReminderApp(viewModel)
                }
            }
        }
    }
}

@Composable
fun EasyReminderApp(viewModel: ReminderViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current

    // Ask once for notification permission (Android 13+).
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // On Android 12 the user can revoke exact-alarm access; guide them to settings.
    var showExactAlarmDialog by remember { mutableStateOf(needsExactAlarmPermission(context)) }
    if (showExactAlarmDialog) {
        AlertDialog(
            onDismissRequest = { showExactAlarmDialog = false },
            title = { Text("Allow alarms", fontSize = 26.sp) },
            text = {
                Text(
                    "Easy Reminder needs permission to ring at the exact time you choose. " +
                        "Please tap Allow on the next screen.",
                    fontSize = 20.sp,
                    lineHeight = 28.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showExactAlarmDialog = false
                    context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM))
                }) { Text("Open Settings", fontSize = 20.sp) }
            },
            dismissButton = {
                TextButton(onClick = { showExactAlarmDialog = false }) {
                    Text("Not now", fontSize = 20.sp)
                }
            }
        )
    }

    val reminders by viewModel.reminders.collectAsState()
    var showForm by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf(-1L) }
    var pendingDelete by remember { mutableStateOf<Reminder?>(null) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val editingReminder = reminders.find { it.id == editingId }

    if (showSettings) {
        BackHandler { showSettings = false }
        SettingsScreen(viewModel = viewModel, onBack = { showSettings = false })
    } else if (showForm) {
        BackHandler {
            showForm = false
            editingId = -1L
        }
        AddReminderScreen(
            initial = editingReminder,
            onSave = { text, timeMillis, repeat ->
                if (editingReminder != null) {
                    viewModel.update(editingReminder.id, text, timeMillis, repeat)
                } else {
                    viewModel.save(text, timeMillis, repeat)
                }
                showForm = false
                editingId = -1L
            },
            onCancel = {
                showForm = false
                editingId = -1L
            }
        )
    } else {
        HomeScreen(
            reminders = reminders,
            onAddClick = {
                editingId = -1L
                showForm = true
            },
            onEdit = { reminder ->
                editingId = reminder.id
                showForm = true
            },
            onDeleteRequest = { pendingDelete = it },
            onSettingsClick = { showSettings = true }
        )
    }

    pendingDelete?.let { reminder ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete this reminder?", fontSize = 26.sp) },
            text = {
                Text(
                    "“${reminder.text}”\n${formatReminderTime(reminder.timeMillis)}",
                    fontSize = 22.sp,
                    lineHeight = 32.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(reminder)
                    pendingDelete = null
                }) {
                    Text(
                        "Yes, Delete",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel", fontSize = 22.sp)
                }
            }
        )
    }
}

private fun needsExactAlarmPermission(context: Context): Boolean {
    // USE_EXACT_ALARM covers Android 13+; only 12/12L need the user-granted permission.
    if (Build.VERSION.SDK_INT !in 31..32) return false
    val alarmManager = context.getSystemService(AlarmManager::class.java)
    return !alarmManager.canScheduleExactAlarms()
}

@Composable
fun HomeScreen(
    reminders: List<Reminder>,
    onAddClick: () -> Unit,
    onEdit: (Reminder) -> Unit,
    onDeleteRequest: (Reminder) -> Unit,
    onSettingsClick: () -> Unit
) {
    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth()) {
                Text(
                    text = "Easy Reminder",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.Center)
                )
                IconButton(
                    onClick = onSettingsClick,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(52.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }
            Spacer(Modifier.height(20.dp))

            Button(
                onClick = onAddClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text("New Reminder", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(28.dp))
            Text(
                text = "Upcoming Reminders",
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(12.dp))

            if (reminders.isEmpty()) {
                Text(
                    text = "No reminders yet.\n\nTap the big blue button above to add one.",
                    fontSize = 22.sp,
                    lineHeight = 32.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 40.dp)
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(reminders, key = { it.id }) { reminder ->
                        ReminderCard(
                            reminder = reminder,
                            onEdit = { onEdit(reminder) },
                            onDelete = { onDeleteRequest(reminder) }
                        )
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ReminderCard(reminder: Reminder, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(
        onClick = onEdit,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Notifications,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = reminder.text,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = formatReminderTime(reminder.timeMillis),
                    fontSize = 20.sp,
                    color = MaterialTheme.colorScheme.primary
                )
                if (reminder.repeat != RepeatMode.NONE) {
                    Text(
                        text = "Repeats ${reminder.repeat.label.lowercase()}",
                        fontSize = 18.sp,
                        color = MaterialTheme.colorScheme.secondary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            IconButton(onClick = onEdit, modifier = Modifier.size(56.dp)) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = "Edit reminder",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(56.dp)) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete reminder",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

private val QUICK_PICKS = listOf(
    "💊" to "Take Medicine",
    "💧" to "Drink Water",
    "🍽️" to "Eat Food",
    "🚶" to "Go for a Walk",
    "🩺" to "Doctor Visit",
    "📞" to "Call Family"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddReminderScreen(
    initial: Reminder? = null,
    onSave: (text: String, timeMillis: Long, repeat: RepeatMode) -> Unit,
    onCancel: () -> Unit
) {
    val initialDateTime = remember(initial) {
        initial?.let {
            Instant.ofEpochMilli(it.timeMillis).atZone(ZoneId.systemDefault()).toLocalDateTime()
        }
    }
    var text by rememberSaveable(initial) { mutableStateOf(initial?.text ?: "") }
    var dateEpochDay by rememberSaveable(initial) {
        mutableStateOf((initialDateTime?.toLocalDate() ?: LocalDate.now()).toEpochDay())
    }
    val defaultTime = remember { LocalTime.now().plusHours(1).withMinute(0) }
    var hour by rememberSaveable(initial) {
        mutableStateOf(initialDateTime?.hour ?: defaultTime.hour)
    }
    var minute by rememberSaveable(initial) {
        mutableStateOf(initialDateTime?.minute ?: defaultTime.minute)
    }
    var repeat by rememberSaveable(initial) {
        mutableStateOf(initial?.repeat ?: RepeatMode.NONE)
    }
    var error by remember { mutableStateOf<String?>(null) }

    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val speechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val heard = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!heard.isNullOrBlank()) {
                text = heard
                error = null
            }
        }
    }
    fun launchVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Say your reminder, like \"Take Medicine\"")
        }
        if (intent.resolveActivity(context.packageManager) != null) {
            speechLauncher.launch(intent)
        } else {
            error = "Voice input isn't available on this device."
        }
    }

    val selectedDate = LocalDate.ofEpochDay(dateEpochDay)

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = if (initial == null) "New Reminder" else "Edit Reminder",
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(28.dp))

            Text("Reminder:", fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                },
                modifier = Modifier.fillMaxWidth(),
                textStyle = TextStyle(fontSize = 26.sp),
                placeholder = {
                    Text("e.g. Take Medicine", fontSize = 24.sp)
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp)
            )

            Spacer(Modifier.height(12.dp))
            Text("Or tap one:", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QUICK_PICKS.forEach { (emoji, label) ->
                    FilterChip(
                        selected = text == label,
                        onClick = {
                            text = label
                            error = null
                        },
                        label = {
                            Text(
                                text = "$emoji $label",
                                fontSize = 20.sp,
                                modifier = Modifier.padding(vertical = 10.dp)
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { launchVoiceInput() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("🎤", fontSize = 26.sp)
                Spacer(Modifier.width(12.dp))
                Text("Speak Reminder", fontSize = 24.sp)
            }

            Spacer(Modifier.height(24.dp))
            Text("Date:", fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showDatePicker = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.DateRange,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(formatDate(selectedDate), fontSize = 24.sp)
            }

            Spacer(Modifier.height(24.dp))
            Text("Time:", fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showTimePicker = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Notifications,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(formatTime(hour, minute), fontSize = 24.sp)
            }

            Spacer(Modifier.height(24.dp))
            Text("Repeat:", fontSize = 24.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RepeatMode.entries.forEach { mode ->
                    FilterChip(
                        selected = repeat == mode,
                        onClick = { repeat = mode },
                        label = {
                            Text(
                                text = mode.label,
                                fontSize = 22.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp)
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary
                        )
                    )
                }
            }

            error?.let {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = it,
                    fontSize = 20.sp,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(32.dp))
            Button(
                onClick = {
                    val trimmed = text.trim()
                    val timeMillis = LocalDateTime.of(selectedDate, LocalTime.of(hour, minute))
                        .atZone(ZoneId.systemDefault())
                        .toInstant()
                        .toEpochMilli()
                    when {
                        trimmed.isEmpty() ->
                            error = "Please type what to remind you about."
                        timeMillis <= System.currentTimeMillis() ->
                            error = "Please pick a date and time in the future."
                        else -> onSave(trimmed, timeMillis, repeat)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp),
                shape = RoundedCornerShape(20.dp)
            ) {
                Text("SAVE REMINDER", fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }

            Spacer(Modifier.height(12.dp))
            TextButton(
                onClick = onCancel,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
            ) {
                Text("Cancel", fontSize = 24.sp)
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = selectedDate
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
                .toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        dateEpochDay = Instant.ofEpochMilli(millis)
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                            .toEpochDay()
                        error = null
                    }
                    showDatePicker = false
                }) { Text("OK", fontSize = 22.sp) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel", fontSize = 22.sp)
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = hour,
            initialMinute = minute,
            is24Hour = false
        )
        Dialog(onDismissRequest = { showTimePicker = false }) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                tonalElevation = 6.dp
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Select Time",
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 20.dp)
                    )
                    TimePicker(state = timePickerState)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showTimePicker = false }) {
                            Text("Cancel", fontSize = 22.sp)
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = {
                            hour = timePickerState.hour
                            minute = timePickerState.minute
                            error = null
                            showTimePicker = false
                        }) { Text("OK", fontSize = 22.sp) }
                    }
                }
            }
        }
    }
}
