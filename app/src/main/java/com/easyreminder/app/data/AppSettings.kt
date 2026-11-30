package com.easyreminder.app.data

import android.content.Context
import android.net.Uri

class AppSettings(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Null means "use the phone's default alarm sound". */
    var alarmToneUri: Uri?
        get() = prefs.getString(KEY_TONE, null)?.let(Uri::parse)
        set(value) = prefs.edit().putString(KEY_TONE, value?.toString()).apply()

    var calendarSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_CALENDAR, false)
        set(value) = prefs.edit().putBoolean(KEY_CALENDAR, value).apply()

    var calendarAccount: String?
        get() = prefs.getString(KEY_ACCOUNT, null)
        set(value) = prefs.edit().putString(KEY_ACCOUNT, value).apply()

    /** Multiplies all text sizes: 1.0 Normal, 1.15 Large, 1.3 Extra Large. */
    var textScale: Float
        get() = prefs.getFloat(KEY_TEXT_SCALE, 1f)
        set(value) = prefs.edit().putFloat(KEY_TEXT_SCALE, value).apply()

    private companion object {
        const val KEY_TEXT_SCALE = "text_scale"
        const val KEY_ACCOUNT = "calendar_account"
        const val KEY_TONE = "alarm_tone_uri"
        const val KEY_CALENDAR = "calendar_sync_enabled"
    }
}
