package com.easyreminder.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.easyreminder.app.alarm.AlarmScheduler
import com.easyreminder.app.data.AppSettings
import com.easyreminder.app.data.CalendarChangeJob
import com.easyreminder.app.data.CalendarSync
import com.easyreminder.app.data.Reminder
import com.easyreminder.app.data.ReminderDatabase
import com.easyreminder.app.data.RepeatMode
import com.easyreminder.app.ui.spokenWhen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ReminderViewModel(application: Application) : AndroidViewModel(application) {

    private val dao = ReminderDatabase.get(application).reminderDao()
    private val scheduler = AlarmScheduler(application)
    private val settings = AppSettings(application)
    private val calendar = CalendarSync(application)
    private val speaker = Speaker(application)

    val reminders: StateFlow<List<Reminder>> =
        dao.upcoming(System.currentTimeMillis())
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _alarmTone = MutableStateFlow(settings.alarmToneUri)
    val alarmTone: StateFlow<Uri?> = _alarmTone.asStateFlow()

    private val _calendarSync = MutableStateFlow(calendar.isActive())
    val calendarSync: StateFlow<Boolean> = _calendarSync.asStateFlow()

    private val _calendarAccount = MutableStateFlow(settings.calendarAccount)
    val calendarAccount: StateFlow<String?> = _calendarAccount.asStateFlow()

    /** Non-null while the user needs to pick which Google account to sync with. */
    private val _accountChoices = MutableStateFlow<List<String>?>(null)
    val accountChoices: StateFlow<List<String>?> = _accountChoices.asStateFlow()

    private val _textScale = MutableStateFlow(settings.textScale)
    val textScale: StateFlow<Float> = _textScale.asStateFlow()

    /** Short "Saved!" banner text shown on the home screen after saving. */
    private val _savedMessage = MutableStateFlow<String?>(null)
    val savedMessage: StateFlow<String?> = _savedMessage.asStateFlow()

    /** Warning shown in Settings when Android won't upload reminders to Google. */
    private val _syncProblem = MutableStateFlow<String?>(null)
    val syncProblem: StateFlow<String?> = _syncProblem.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _syncMessage = MutableStateFlow<String?>(null)
    val syncMessage: StateFlow<String?> = _syncMessage.asStateFlow()

    init {
        // Clean up reminders that already fired more than a day ago.
        viewModelScope.launch {
            dao.deleteOlderThan(System.currentTimeMillis() - DAY_MILLIS)
        }
        CalendarChangeJob.schedule(application)
    }

    /** On app open: pick up anything changed in Google Calendar, quietly. */
    fun refreshFromCalendar() {
        if (!calendar.isActive()) {
            _syncProblem.value = null
            return
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                _syncProblem.value = calendar.syncProblem()
                calendar.requestRefresh()
                calendar.syncAll(dao, scheduler)
            }
        }
    }

    fun save(text: String, timeMillis: Long, repeat: RepeatMode) {
        viewModelScope.launch {
            val reminder = Reminder(text = text, timeMillis = timeMillis, repeat = repeat)
            val saved = reminder.copy(id = dao.insert(reminder))
            scheduler.schedule(saved)
            confirmSaved(timeMillis)
            syncToCalendar(saved)
        }
    }

    fun update(id: Long, text: String, timeMillis: Long, repeat: RepeatMode) {
        viewModelScope.launch {
            val eventId = dao.byId(id)?.calendarEventId
            val updated = Reminder(
                id = id, text = text, timeMillis = timeMillis, repeat = repeat,
                calendarEventId = eventId
            )
            dao.update(updated)
            // Same id reuses the alarm's PendingIntent, replacing the old schedule.
            scheduler.schedule(updated)
            confirmSaved(timeMillis)
            syncToCalendar(updated)
        }
    }

    fun delete(reminder: Reminder) {
        viewModelScope.launch {
            scheduler.cancel(reminder.id)
            dao.deleteById(reminder.id)
            withContext(Dispatchers.IO) { calendar.delete(reminder.calendarEventId) }
        }
    }

    fun setTextScale(scale: Float) {
        settings.textScale = scale
        _textScale.value = scale
    }

    fun clearSavedMessage() {
        _savedMessage.value = null
    }

    /** Reads the time back so AM/PM or wrong-day mistakes are caught right away. */
    private fun confirmSaved(timeMillis: Long) {
        val sentence = "Reminder set for ${spokenWhen(timeMillis)}."
        _savedMessage.value = "Saved! $sentence"
        speaker.say(sentence)
    }

    override fun onCleared() {
        speaker.shutdown()
    }

    fun setAlarmTone(uri: Uri?) {
        settings.alarmToneUri = uri
        _alarmTone.value = uri
    }

    /** Call only after calendar permission has been granted. Always asks which account to use. */
    fun chooseCalendarAccount() {
        viewModelScope.launch {
            val accounts = withContext(Dispatchers.IO) { calendar.googleAccounts() }
            if (accounts.isEmpty()) {
                _syncMessage.value =
                    "No Google account found on this phone. Please add your Google account first."
                return@launch
            }
            _accountChoices.value = accounts.map { it.name }
        }
    }

    fun cancelAccountChoice() {
        _accountChoices.value = null
    }

    fun selectCalendarAccount(account: String) {
        _accountChoices.value = null
        viewModelScope.launch {
            if (settings.calendarAccount != account) {
                // Events made in the previous account stay there; recreate them in the new one.
                dao.clearCalendarEventIds()
            }
            settings.calendarAccount = account
            settings.calendarSyncEnabled = true
            _calendarAccount.value = account
            _calendarSync.value = true
            CalendarChangeJob.schedule(getApplication())
            syncNow()
        }
    }

    fun disableCalendarSync() {
        settings.calendarSyncEnabled = false
        _calendarSync.value = false
        _syncMessage.value = null
        _syncProblem.value = null
        CalendarChangeJob.schedule(getApplication())
    }

    /** Full round trip: push to the phone's calendar, sync it with Google, pull changes back. */
    fun syncNow() {
        if (_syncing.value) return
        viewModelScope.launch {
            _syncing.value = true
            _syncMessage.value = "Syncing with Google Calendar… please wait."
            val problem = withContext(Dispatchers.IO) { calendar.syncProblem() }
            _syncProblem.value = problem
            if (problem != null) {
                withContext(Dispatchers.IO) { calendar.syncAll(dao, scheduler) }
                _syncMessage.value = null
                _syncing.value = false
                return@launch
            }
            val (test, result) = withContext(Dispatchers.IO) {
                val pushed = calendar.syncAll(dao, scheduler)
                // Syncs with Google and proves the round trip with a throwaway event.
                val test = calendar.testConnection()
                val pulled = calendar.syncAll(dao, scheduler)
                test to CalendarSync.SyncResult(
                    pushed.restored + pulled.restored,
                    pushed.changed + pulled.changed,
                    pushed.removed + pulled.removed
                )
            }
            val details = buildList {
                if (result.restored > 0) add("${result.restored} added")
                if (result.changed > 0) add("${result.changed} changed")
                if (result.removed > 0) add("${result.removed} removed")
            }
            val changes = if (details.isEmpty()) "" else " (" + details.joinToString(", ") + ")"
            _syncMessage.value = when (test) {
                CalendarSync.ConnectionTest.REACHED_GOOGLE ->
                    "✓ Connected! Your reminders are reaching Google Calendar " +
                        "for ${settings.calendarAccount}.$changes"
                CalendarSync.ConnectionTest.NO_ANSWER ->
                    "⚠️ Google Calendar didn't answer. Please check the internet and tap Sync Now again."
                CalendarSync.ConnectionTest.NOT_CONFIRMED ->
                    "⚠️ Sync ran, but Google didn't confirm it got your reminders. " +
                        "Please check the internet and tap Sync Now again."
                CalendarSync.ConnectionTest.NOT_RUN ->
                    "⚠️ Couldn't test the connection to Google Calendar. Please try again."
            }
            _syncing.value = false
        }
    }

    fun showMessage(message: String) {
        _syncMessage.value = message
    }

    private suspend fun syncToCalendar(reminder: Reminder) {
        val eventId = withContext(Dispatchers.IO) { calendar.upsert(reminder) }
        if (eventId != reminder.calendarEventId) {
            dao.update(reminder.copy(calendarEventId = eventId))
        }
    }

    private companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
