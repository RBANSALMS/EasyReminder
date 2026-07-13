package com.easyreminder.app.data

import java.time.Instant
import java.time.ZoneId

enum class RepeatMode(val label: String) {
    NONE("Once"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly")
}

/**
 * The next occurrence of a repeating reminder that lies in the future,
 * catching up over any occurrences missed while the phone was off.
 */
fun nextOccurrence(timeMillis: Long, repeat: RepeatMode, nowMillis: Long): Long {
    if (repeat == RepeatMode.NONE) return timeMillis
    val zone = ZoneId.systemDefault()
    var dateTime = Instant.ofEpochMilli(timeMillis).atZone(zone).toLocalDateTime()
    var nextMillis: Long
    do {
        dateTime = when (repeat) {
            RepeatMode.DAILY -> dateTime.plusDays(1)
            RepeatMode.WEEKLY -> dateTime.plusWeeks(1)
            RepeatMode.MONTHLY -> dateTime.plusMonths(1)
            RepeatMode.YEARLY -> dateTime.plusYears(1)
            RepeatMode.NONE -> return timeMillis
        }
        nextMillis = dateTime.atZone(zone).toInstant().toEpochMilli()
    } while (nextMillis <= nowMillis)
    return nextMillis
}
