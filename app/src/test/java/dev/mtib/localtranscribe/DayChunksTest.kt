package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.recording.DayChunks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DayChunksTest {
    private val msk = TimeZone.getTimeZone("Europe/Moscow")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        Calendar.getInstance(msk).apply {
            set(year, month - 1, day, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun startOfDayIsMidnight() {
        val noon = at(2026, 12, 8, 12, 34)
        assertEquals(at(2026, 12, 8, 0, 0), DayChunks.startOfDay(noon, msk))
    }

    @Test
    fun sameDayWithinOneDay() {
        assertTrue(DayChunks.sameDay(at(2026, 12, 8, 0, 0), at(2026, 12, 8, 23, 59, 59), msk))
    }

    @Test
    fun midnightStartsNewDay() {
        assertFalse(DayChunks.sameDay(at(2026, 12, 8, 23, 59, 59), at(2026, 12, 9, 0, 0), msk))
    }

    @Test
    fun rollsOverAfterThirtyMinutes() {
        val start = at(2026, 12, 8, 13, 23)
        assertFalse(DayChunks.shouldRollOver(start, start + DayChunks.CHUNK_MS - 1, zone = msk))
        assertTrue(DayChunks.shouldRollOver(start, start + DayChunks.CHUNK_MS, zone = msk))
    }

    @Test
    fun rollsOverAtMidnightEvenIfChunkIsShort() {
        val start = at(2026, 12, 8, 23, 58)
        assertTrue(DayChunks.shouldRollOver(start, at(2026, 12, 9, 0, 0, 1), zone = msk))
        assertFalse(DayChunks.shouldRollOver(start, at(2026, 12, 8, 23, 59, 59), zone = msk))
    }

    @Test
    fun chunkIsHalfAnHour() {
        assertEquals(30 * 60 * 1000L, DayChunks.CHUNK_MS)
    }
}
