package dev.mtib.localtranscribe.phone.ui

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Recording header timestamp in the phone's language: "1 дек · 17:20", with the year added when
 * the recording is not from the current year.
 */
fun formatTimestamp(epochMs: Long): String {
    val date = Date(epochMs)
    val when_ = Calendar.getInstance().apply { time = date }
    val thisYear = Calendar.getInstance().get(Calendar.YEAR)
    val pattern = if (when_.get(Calendar.YEAR) == thisYear) "d MMM · HH:mm" else "d MMM yyyy · HH:mm"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(date)
}

fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

/** "H:MM:SS" for the whole-day total, where a minute count alone becomes unreadable. */
fun formatDurationHms(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return "%d:%02d:%02d".format(hours, minutes, seconds)
}
