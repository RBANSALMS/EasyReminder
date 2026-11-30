package com.easyreminder.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val timeFormatter = DateTimeFormatter.ofPattern("h:mm a")
private val dateFormatter = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")
private val shortDateFormatter = DateTimeFormatter.ofPattern("EEE, d MMM")

fun formatDate(date: LocalDate): String = date.format(dateFormatter)

fun formatTime(hour: Int, minute: Int): String =
    LocalTime.of(hour, minute).format(timeFormatter)

/** For speech: "8 PM" or "8:30 PM". */
fun spokenTime(time: LocalTime): String =
    if (time.minute == 0) time.format(DateTimeFormatter.ofPattern("h a"))
    else time.format(timeFormatter)

/** For speech: "today at 8 PM", "tomorrow at 9 AM", "on Monday, 14 July at 8 AM". */
fun spokenWhen(timeMillis: Long): String {
    val dateTime = Instant.ofEpochMilli(timeMillis).atZone(ZoneId.systemDefault())
    val time = spokenTime(dateTime.toLocalTime())
    val today = LocalDate.now()
    return when (dateTime.toLocalDate()) {
        today -> "today at $time"
        today.plusDays(1) -> "tomorrow at $time"
        else -> "on ${dateTime.toLocalDate().format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))} at $time"
    }
}

/** e.g. "Today 8:30 PM", "Tomorrow 10:00 AM", "Mon, 14 Jul 8:00 AM" */
fun formatReminderTime(timeMillis: Long): String {
    val dateTime = Instant.ofEpochMilli(timeMillis).atZone(ZoneId.systemDefault())
    val time = dateTime.toLocalTime().format(timeFormatter)
    val today = LocalDate.now()
    return when (dateTime.toLocalDate()) {
        today -> "Today $time"
        today.plusDays(1) -> "Tomorrow $time"
        else -> "${dateTime.toLocalDate().format(shortDateFormatter)} $time"
    }
}
