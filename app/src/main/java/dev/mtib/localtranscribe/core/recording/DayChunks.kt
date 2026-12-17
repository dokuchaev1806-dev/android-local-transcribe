package dev.mtib.localtranscribe.core.recording

import java.util.Calendar
import java.util.TimeZone

/**
 * Where one day's recording bends into the next: every thirty minutes, and at midnight.
 * Kept free of Android so the rules can be tested on a plain JVM.
 */
object DayChunks {
    const val CHUNK_MS = 30L * 60 * 1000

    fun sameDay(a: Long, b: Long, zone: TimeZone = TimeZone.getDefault()): Boolean {
        val left = calendar(a, zone)
        val right = calendar(b, zone)
        return left.get(Calendar.YEAR) == right.get(Calendar.YEAR) &&
            left.get(Calendar.DAY_OF_YEAR) == right.get(Calendar.DAY_OF_YEAR)
    }

    fun startOfDay(at: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val calendar = Calendar.getInstance(zone).apply {
            timeInMillis = at
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return calendar.timeInMillis
    }

    /** True when the piece that started at [startedAt] has to be closed and a new one opened. */
    fun shouldRollOver(
        startedAt: Long,
        nowMs: Long,
        chunkMs: Long = CHUNK_MS,
        zone: TimeZone = TimeZone.getDefault(),
    ): Boolean = nowMs - startedAt >= chunkMs || !sameDay(startedAt, nowMs, zone)

    private fun calendar(at: Long, zone: TimeZone): Calendar =
        Calendar.getInstance(zone).apply { timeInMillis = at }
}
