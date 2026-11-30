package com.easyreminder.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ReminderDao {

    @Insert
    suspend fun insert(reminder: Reminder): Long

    @Update
    suspend fun update(reminder: Reminder)

    @Query("DELETE FROM reminders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM reminders WHERE timeMillis >= :now ORDER BY timeMillis ASC")
    fun upcoming(now: Long): Flow<List<Reminder>>

    @Query("SELECT * FROM reminders WHERE timeMillis >= :now ORDER BY timeMillis ASC")
    suspend fun upcomingOnce(now: Long): List<Reminder>

    @Query("SELECT * FROM reminders")
    suspend fun getAll(): List<Reminder>

    @Query("SELECT * FROM reminders WHERE id = :id")
    suspend fun byId(id: Long): Reminder?

    @Query("UPDATE reminders SET calendarEventId = NULL")
    suspend fun clearCalendarEventIds()

    @Query("DELETE FROM reminders WHERE timeMillis < :cutoff AND repeat = 'NONE'")
    suspend fun deleteOlderThan(cutoff: Long)
}
