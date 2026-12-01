package dev.mtib.localtranscribe.phone.ui

import dev.mtib.localtranscribe.core.session.RecordingSession
import java.util.Calendar

/** All recordings of one local calendar day, newest first, with the day's start instant. */
data class DayGroup(
    val dayStart: Long,
    val sessions: List<RecordingSession>,
) {
    val totalMs: Long get() = sessions.sumOf { it.meta.durationMs }
}

/** Splits a newest-first recording list into day groups, preserving that order. */
fun groupByDay(sessions: List<RecordingSession>): List<DayGroup> =
    sessions
        .groupBy { startOfDay(it.meta.createdAt) }
        .map { (day, list) -> DayGroup(day, list.sortedByDescending { it.meta.createdAt }) }
        .sortedByDescending { it.dayStart }

/** First millisecond of the local day containing [epochMs]. */
fun startOfDay(epochMs: Long): Long = Calendar.getInstance().apply {
    timeInMillis = epochMs
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

fun isToday(epochMs: Long): Boolean = sameDay(epochMs, System.currentTimeMillis())

/** The calendar day before today: one millisecond before today's start is always yesterday. */
fun isYesterday(epochMs: Long): Boolean =
    sameDay(epochMs, startOfDay(System.currentTimeMillis()) - 1L)

/** Compares only the calendar day, so it stays right across DST shifts. */
fun sameDay(a: Long, b: Long): Boolean {
    val left = Calendar.getInstance().apply { timeInMillis = a }
    val right = Calendar.getInstance().apply { timeInMillis = b }
    return left.get(Calendar.YEAR) == right.get(Calendar.YEAR) &&
        left.get(Calendar.DAY_OF_YEAR) == right.get(Calendar.DAY_OF_YEAR)
}
