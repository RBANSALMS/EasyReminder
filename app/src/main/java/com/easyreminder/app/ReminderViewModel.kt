package com.easyreminder.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.easyreminder.app.alarm.AlarmScheduler
import com.easyreminder.app.data.Reminder
import com.easyreminder.app.data.ReminderDatabase
import com.easyreminder.app.data.RepeatMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ReminderViewModel(application: Application) : AndroidViewModel(application) {

    private val dao = ReminderDatabase.get(application).reminderDao()
    private val scheduler = AlarmScheduler(application)

    val reminders: StateFlow<List<Reminder>> =
        dao.upcoming(System.currentTimeMillis())
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Clean up reminders that already fired more than a day ago.
        viewModelScope.launch {
            dao.deleteOlderThan(System.currentTimeMillis() - DAY_MILLIS)
        }
    }

    fun save(text: String, timeMillis: Long, repeat: RepeatMode) {
        viewModelScope.launch {
            val reminder = Reminder(text = text, timeMillis = timeMillis, repeat = repeat)
            val id = dao.insert(reminder)
            scheduler.schedule(reminder.copy(id = id))
        }
    }

    fun update(id: Long, text: String, timeMillis: Long, repeat: RepeatMode) {
        viewModelScope.launch {
            val updated = Reminder(id = id, text = text, timeMillis = timeMillis, repeat = repeat)
            dao.update(updated)
            // Same id reuses the alarm's PendingIntent, replacing the old schedule.
            scheduler.schedule(updated)
        }
    }

    fun delete(reminder: Reminder) {
        viewModelScope.launch {
            scheduler.cancel(reminder.id)
            dao.deleteById(reminder.id)
        }
    }

    private companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
