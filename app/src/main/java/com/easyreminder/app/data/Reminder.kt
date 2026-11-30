package com.easyreminder.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "reminders")
data class Reminder(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val timeMillis: Long,
    val repeat: RepeatMode = RepeatMode.NONE,
    val calendarEventId: Long? = null
)
