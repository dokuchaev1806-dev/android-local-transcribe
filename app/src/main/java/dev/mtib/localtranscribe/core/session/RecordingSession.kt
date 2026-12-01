package dev.mtib.localtranscribe.core.session

import kotlinx.serialization.Serializable

@Serializable
data class RecordingMeta(
    val id: String,
    val createdAt: Long,
    val durationMs: Long,
    val sampleRate: Int,
    val origin: String,
    /** True once the WAV was pruned for storage; the transcript and metadata stay. */
    val audioDeleted: Boolean = false,
)

/** A recording on disk: metadata plus the (lazily loaded) transcript text. */
data class RecordingSession(
    val meta: RecordingMeta,
    val transcript: String,
) {
    val id: String get() = meta.id
}
