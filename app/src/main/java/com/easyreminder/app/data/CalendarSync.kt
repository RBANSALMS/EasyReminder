package com.easyreminder.app.data

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.core.content.ContextCompat
import com.easyreminder.app.alarm.AlarmScheduler
import java.time.ZoneId

/**
 * Mirrors reminders into the user's main Google Calendar as events without
 * calendar alerts (the app does the ringing), and restores them on a new phone.
 * Non-sync-adapter apps can't create a calendar on a Google account, so events
 * go into the primary calendar and are identified by [MARKER] in the description.
 */
class CalendarSync(context: Context) {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val settings = AppSettings(appContext)

    fun hasPermission(): Boolean =
        listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR).all {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }

    fun isActive(): Boolean = settings.calendarSyncEnabled && hasPermission()

    data class GoogleAccount(val name: String, val calendarId: Long)

    /** One entry per Google account on the phone, pointing at that account's main calendar. */
    fun googleAccounts(): List<GoogleAccount> {
        if (!hasPermission()) return emptyList()
        val projection = arrayOf(
            Calendars._ID, Calendars.IS_PRIMARY, Calendars.ACCOUNT_NAME, Calendars.OWNER_ACCOUNT
        )
        val selection = "${Calendars.ACCOUNT_TYPE} = ? AND ${Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val args = arrayOf(GOOGLE_ACCOUNT_TYPE, Calendars.CAL_ACCESS_CONTRIBUTOR.toString())
        val primary = linkedMapOf<String, Long>()
        val fallback = linkedMapOf<String, Long>()
        try {
            resolver.query(Calendars.CONTENT_URI, projection, selection, args, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val account = c.getString(2)
                    if (account != null) {
                        val isPrimary = c.getInt(1) == 1 || account == c.getString(3)
                        if (isPrimary) primary.putIfAbsent(account, id)
                        fallback.putIfAbsent(account, id)
                    }
                }
            }
        } catch (_: SecurityException) {
            return emptyList()
        }
        return fallback.keys.map { GoogleAccount(it, primary[it] ?: fallback.getValue(it)) }
    }

    /** The chosen account's calendar, or null if it's no longer on the phone. */
    fun selectedCalendarId(): Long? {
        val account = settings.calendarAccount ?: return null
        return googleAccounts().find { it.name == account }?.calendarId
    }

    /** Creates or updates the reminder's event; returns the event id to store. */
    fun upsert(reminder: Reminder): Long? {
        if (!isActive()) return reminder.calendarEventId
        return try {
            val calendarId = selectedCalendarId() ?: return reminder.calendarEventId
            val values = ContentValues().apply {
                put(Events.CALENDAR_ID, calendarId)
                put(Events.TITLE, reminder.text)
                put(Events.DESCRIPTION, MARKER)
                put(Events.DTSTART, reminder.timeMillis)
                put(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
                put(Events.HAS_ALARM, 0)
                val rule = toRrule(reminder.repeat)
                if (rule == null) {
                    put(Events.DTEND, reminder.timeMillis + EVENT_LENGTH_MILLIS)
                    putNull(Events.RRULE)
                    putNull(Events.DURATION)
                } else {
                    put(Events.RRULE, rule)
                    put(Events.DURATION, "PT15M")
                    putNull(Events.DTEND)
                }
            }
            reminder.calendarEventId?.let { id ->
                val uri = ContentUris.withAppendedId(Events.CONTENT_URI, id)
                if (resolver.update(uri, values, null, null) > 0) return id
            }
            resolver.insert(Events.CONTENT_URI, values)?.let(ContentUris::parseId)
        } catch (_: SecurityException) {
            reminder.calendarEventId
        }
    }

    fun delete(eventId: Long?) {
        if (eventId == null || !isActive()) return
        try {
            resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null)
        } catch (_: SecurityException) {
        }
    }

    /**
     * Pushes reminders that have no event yet, then pulls in Easy Reminder events
     * that aren't on this phone (e.g. after moving to a new phone).
     * Returns how many reminders were restored.
     */
    suspend fun syncAll(dao: ReminderDao, scheduler: AlarmScheduler): Int {
        if (!isActive()) return 0
        val calendarId = selectedCalendarId() ?: return 0
        dao.getAll().filter { it.calendarEventId == null }.forEach { reminder ->
            upsert(reminder)?.let { dao.update(reminder.copy(calendarEventId = it)) }
        }

        val now = System.currentTimeMillis()
        var restored = 0
        val projection = arrayOf(Events._ID, Events.TITLE, Events.DTSTART, Events.RRULE)
        val selection = "${Events.DESCRIPTION} = ? AND ${Events.DELETED} = 0 AND " +
            "${Events.CALENDAR_ID} = ?"
        val events = mutableListOf<Reminder>()
        resolver.query(
            Events.CONTENT_URI, projection, selection, arrayOf(MARKER, calendarId.toString()), null
        )?.use { c ->
            while (c.moveToNext()) {
                val repeat = fromRrule(c.getString(3))
                val start = c.getLong(2)
                val time = when {
                    start > now -> start
                    repeat == RepeatMode.NONE -> null
                    else -> nextOccurrence(start, repeat, now)
                }
                if (time != null) {
                    events += Reminder(
                        text = c.getString(1).orEmpty().ifBlank { "Reminder" },
                        timeMillis = time,
                        repeat = repeat,
                        calendarEventId = c.getLong(0)
                    )
                }
            }
        }

        val existing = dao.getAll()
        events.forEach { event ->
            if (existing.any { it.calendarEventId == event.calendarEventId }) return@forEach
            // Same reminder already here (e.g. restored by Android backup): just relink it.
            val match = existing.find { it.text == event.text && it.timeMillis == event.timeMillis }
            if (match != null) {
                dao.update(match.copy(calendarEventId = event.calendarEventId))
            } else {
                val id = dao.insert(event)
                scheduler.schedule(event.copy(id = id))
                restored++
            }
        }
        return restored
    }

    private fun toRrule(repeat: RepeatMode): String? = when (repeat) {
        RepeatMode.NONE -> null
        RepeatMode.DAILY -> "FREQ=DAILY"
        RepeatMode.WEEKLY -> "FREQ=WEEKLY"
        RepeatMode.MONTHLY -> "FREQ=MONTHLY"
        RepeatMode.YEARLY -> "FREQ=YEARLY"
    }

    private fun fromRrule(rule: String?): RepeatMode {
        val freq = rule?.split(';')?.find { it.startsWith("FREQ=") }?.removePrefix("FREQ=")
        return when (freq) {
            "DAILY" -> RepeatMode.DAILY
            "WEEKLY" -> RepeatMode.WEEKLY
            "MONTHLY" -> RepeatMode.MONTHLY
            "YEARLY" -> RepeatMode.YEARLY
            else -> RepeatMode.NONE
        }
    }

    private companion object {
        const val GOOGLE_ACCOUNT_TYPE = "com.google"
        const val MARKER = "Added by Easy Reminder"
        const val EVENT_LENGTH_MILLIS = 15L * 60 * 1000
    }
}
