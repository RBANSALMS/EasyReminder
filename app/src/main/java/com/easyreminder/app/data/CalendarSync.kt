package com.easyreminder.app.data

import android.Manifest
import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import androidx.core.content.ContextCompat
import com.easyreminder.app.alarm.AlarmScheduler
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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

    /** Result of a two-way sync: reminders brought in, changed or removed from the calendar side. */
    data class SyncResult(val restored: Int, val changed: Int, val removed: Int)

    /**
     * Two-way sync. Pushes reminders that have no event yet, then applies what
     * changed in Google Calendar: edited events update their reminder, deleted
     * events remove it, and Easy Reminder events not on this phone are restored.
     */
    suspend fun syncAll(dao: ReminderDao, scheduler: AlarmScheduler): SyncResult =
        lock.withLock { syncLocked(dao, scheduler) }

    private suspend fun syncLocked(dao: ReminderDao, scheduler: AlarmScheduler): SyncResult {
        val none = SyncResult(0, 0, 0)
        if (!isActive()) return none
        val calendarId = selectedCalendarId() ?: return none
        dao.getAll().filter { it.calendarEventId == null }.forEach { reminder ->
            upsert(reminder)?.let { dao.update(reminder.copy(calendarEventId = it)) }
        }

        val now = System.currentTimeMillis()
        // eventId -> reminder as the calendar sees it (timeMillis 0 = one-off already past)
        val events = linkedMapOf<Long, Reminder>()
        val projection = arrayOf(Events._ID, Events.TITLE, Events.DTSTART, Events.RRULE)
        val selection = "${Events.DESCRIPTION} = ? AND ${Events.DELETED} = 0 AND " +
            "${Events.CALENDAR_ID} = ?"
        try {
            resolver.query(
                Events.CONTENT_URI, projection, selection, arrayOf(MARKER, calendarId.toString()), null
            )?.use { c ->
                while (c.moveToNext()) {
                    val repeat = fromRrule(c.getString(3))
                    val start = c.getLong(2)
                    val time = when {
                        start > now -> start
                        repeat == RepeatMode.NONE -> 0L
                        else -> nextOccurrence(start, repeat, now)
                    }
                    val id = c.getLong(0)
                    events[id] = Reminder(
                        text = c.getString(1).orEmpty().ifBlank { "Reminder" },
                        timeMillis = time, repeat = repeat, calendarEventId = id
                    )
                }
            } ?: return none
        } catch (_: SecurityException) {
            return none
        }

        var changed = 0
        var removed = 0
        val existing = dao.getAll()
        existing.filter { it.calendarEventId != null }.forEach { reminder ->
            val event = events[reminder.calendarEventId]
            when {
                // Deleted in Google Calendar.
                event == null -> {
                    scheduler.cancel(reminder.id)
                    dao.deleteById(reminder.id)
                    removed++
                }
                // One-off that's already past, or currently ringing: leave it alone.
                event.timeMillis == 0L || reminder.timeMillis <= now -> Unit
                event.text != reminder.text || event.timeMillis != reminder.timeMillis ||
                    event.repeat != reminder.repeat -> {
                    val updated = reminder.copy(
                        text = event.text, timeMillis = event.timeMillis, repeat = event.repeat
                    )
                    dao.update(updated)
                    scheduler.schedule(updated)
                    changed++
                }
            }
        }

        var restored = 0
        val linked = existing.mapNotNull { it.calendarEventId }.toSet()
        events.values.filter { it.timeMillis > 0 && it.calendarEventId !in linked }.forEach { event ->
            // Same reminder already here (e.g. restored by Android backup): just relink it.
            val match = existing.find {
                it.calendarEventId == null && it.text == event.text && it.timeMillis == event.timeMillis
            }
            if (match != null) {
                dao.update(match.copy(calendarEventId = event.calendarEventId))
            } else {
                val id = dao.insert(event)
                scheduler.schedule(event.copy(id = id))
                restored++
            }
        }
        return SyncResult(restored, changed, removed)
    }

    /**
     * Why events won't reach Google for the chosen account, or null if all is well.
     * The app only writes to the phone's calendar; Android's own Google sync uploads it.
     */
    fun syncProblem(): String? {
        val name = settings.calendarAccount ?: return null
        if (!isActive()) return null
        val account = Account(name, GOOGLE_ACCOUNT_TYPE)
        return try {
            when {
                googleAccounts().none { it.name == name } ->
                    "This Google account is no longer on this phone. Please choose an account again."
                !ContentResolver.getMasterSyncAutomatically() ->
                    "Auto-sync is turned off on this phone, so reminders can't reach Google Calendar. " +
                        "Turn on auto-sync in phone Settings → Accounts."
                ContentResolver.getIsSyncable(account, CalendarContract.AUTHORITY) == 0 ||
                    !ContentResolver.getSyncAutomatically(account, CalendarContract.AUTHORITY) ->
                    "Calendar sync is off for $name on this phone, so reminders can't reach Google " +
                        "Calendar. Turn on Calendar in phone Settings → Accounts → $name → Account sync."
                !calendarSyncsEvents() ->
                    "The main calendar of $name is set not to sync on this phone. " +
                        "Turn it on in the Google Calendar app → Settings."
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun calendarSyncsEvents(): Boolean {
        val id = selectedCalendarId() ?: return true
        resolver.query(
            ContentUris.withAppendedId(Calendars.CONTENT_URI, id),
            arrayOf(Calendars.SYNC_EVENTS), null, null, null
        )?.use { c -> if (c.moveToFirst()) return c.getInt(0) != 0 }
        return true
    }

    /**
     * Asks Android to sync the account's calendar with Google right now and waits
     * (up to [timeoutMillis]) for it to finish. Returns false if it didn't finish in time.
     */
    suspend fun syncWithGoogleAndWait(timeoutMillis: Long = 45_000): Boolean {
        val name = settings.calendarAccount ?: return false
        val account = Account(name, GOOGLE_ACCOUNT_TYPE)
        val authority = CalendarContract.AUTHORITY
        fun busy() = ContentResolver.isSyncActive(account, authority) ||
            ContentResolver.isSyncPending(account, authority)
        return try {
            requestRefresh()
            val deadline = System.currentTimeMillis() + timeoutMillis
            // Give Android a moment to pick the request up before checking it's done.
            val startBy = System.currentTimeMillis() + 5_000
            while (!busy() && System.currentTimeMillis() < startBy) delay(250)
            while (busy()) {
                if (System.currentTimeMillis() > deadline) return false
                delay(500)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    enum class ConnectionTest { REACHED_GOOGLE, NOT_CONFIRMED, NO_ANSWER, NOT_RUN }

    /**
     * Proves the account really syncs with Google: writes a throwaway event,
     * syncs, and checks Google stamped it with its own id (`_SYNC_ID`), which only
     * happens once Google's servers accepted it. Then deletes the event again.
     * Upload and download use the same Android Google sync, so this covers both.
     */
    suspend fun testConnection(): ConnectionTest {
        if (!isActive()) return ConnectionTest.NOT_RUN
        val calendarId = selectedCalendarId() ?: return ConnectionTest.NOT_RUN
        return try {
            deleteTestEvents()
            val now = System.currentTimeMillis()
            val values = ContentValues().apply {
                put(Events.CALENDAR_ID, calendarId)
                put(Events.TITLE, "Easy Reminder – connection test")
                put(Events.DESCRIPTION, TEST_MARKER)
                put(Events.DTSTART, now - EVENT_LENGTH_MILLIS)
                put(Events.DTEND, now)
                put(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
                put(Events.HAS_ALARM, 0)
            }
            val uri = resolver.insert(Events.CONTENT_URI, values) ?: return ConnectionTest.NOT_RUN
            val finished = syncWithGoogleAndWait()
            val syncId = resolver.query(uri, arrayOf(Events._SYNC_ID), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            deleteTestEvents()
            requestRefresh() // send the delete up to Google too
            when {
                !syncId.isNullOrBlank() -> ConnectionTest.REACHED_GOOGLE
                finished -> ConnectionTest.NOT_CONFIRMED
                else -> ConnectionTest.NO_ANSWER
            }
        } catch (_: Exception) {
            ConnectionTest.NOT_RUN
        }
    }

    /** Also cleans up a test event left behind if the app was closed mid-test. */
    private fun deleteTestEvents() {
        resolver.delete(Events.CONTENT_URI, "${Events.DESCRIPTION} = ?", arrayOf(TEST_MARKER))
    }

    /** Asks Android to fetch the latest calendar from Google now (changes then arrive via [CalendarChangeJob]). */
    fun requestRefresh() {
        val account = settings.calendarAccount ?: return
        if (!isActive()) return
        try {
            val extras = Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            }
            ContentResolver.requestSync(
                Account(account, GOOGLE_ACCOUNT_TYPE), CalendarContract.AUTHORITY, extras
            )
        } catch (_: Exception) {
        }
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
        /** One sync at a time across the app and the background job. */
        val lock = Mutex()
        const val GOOGLE_ACCOUNT_TYPE = "com.google"
        const val MARKER = "Added by Easy Reminder"
        const val TEST_MARKER = "Easy Reminder connection test - safe to delete"
        const val EVENT_LENGTH_MILLIS = 15L * 60 * 1000
    }
}
