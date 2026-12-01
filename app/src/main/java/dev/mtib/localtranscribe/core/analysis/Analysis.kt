package dev.mtib.localtranscribe.core.analysis

import kotlinx.serialization.Serializable

@Serializable
data class AnalysisTask(
    val text: String,
    val due: String? = null,
    /** Resolved moment for a reminder, epoch millis; null when the text names no usable time. */
    val dueAt: Long? = null,
)

/** One durable fact worth keeping beyond the chunk it was said in. */
@Serializable
data class MemoryFact(
    val text: String,
    val who: String? = null,
)

/** What DeepSeek made of one recording: the parts the app shows and later stages build on. */
@Serializable
data class Analysis(
    val summary: String = "",
    val important: List<String> = emptyList(),
    val events: List<String> = emptyList(),
    val tasks: List<AnalysisTask> = emptyList(),
    val completed: List<String> = emptyList(),
    val topics: List<String> = emptyList(),
    val facts: List<MemoryFact> = emptyList(),
    val model: String = "",
    val analyzedAt: Long = 0L,
) {
    val isEmpty: Boolean
        get() = summary.isBlank() && important.isEmpty() && events.isEmpty() && tasks.isEmpty()
}

/** One recording's analysis file: the result, or the last error plus how often we tried. */
@Serializable
data class AnalysisRecord(
    val analysis: Analysis? = null,
    val error: String? = null,
    val attempts: Int = 0,
    val updatedAt: Long = 0L,
) {
    val isDone: Boolean get() = analysis != null && !analysis.isEmpty
    val mayRetry: Boolean get() = analysis == null && attempts < MAX_ATTEMPTS

    companion object {
        const val MAX_ATTEMPTS = 3
    }
}
