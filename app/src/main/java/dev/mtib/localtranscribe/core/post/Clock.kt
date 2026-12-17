package dev.mtib.localtranscribe.core.post

import java.util.Locale

/** A position in the recording as it appears in the finished transcript: [MM:SS] or [H:MM:SS]. */
object Clock {
    const val DEFAULT_RATE = 16000

    fun stamp(samples: Long, sampleRate: Int = DEFAULT_RATE): String {
        val total = samples * 1000 / sampleRate / 1000
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }
}
