package com.easyreminder.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class Converters {
    @TypeConverter
    fun fromRepeatMode(mode: RepeatMode): String = mode.name

    @TypeConverter
    fun toRepeatMode(name: String): RepeatMode =
        runCatching { RepeatMode.valueOf(name) }.getOrDefault(RepeatMode.NONE)
}

@Database(entities = [Reminder::class], version = 2, exportSchema = false)
@TypeConverters(Converters::class)
abstract class ReminderDatabase : RoomDatabase() {

    abstract fun reminderDao(): ReminderDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE reminders ADD COLUMN repeat TEXT NOT NULL DEFAULT 'NONE'"
                )
            }
        }

        @Volatile
        private var instance: ReminderDatabase? = null

        fun get(context: Context): ReminderDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    ReminderDatabase::class.java,
                    "reminders.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
