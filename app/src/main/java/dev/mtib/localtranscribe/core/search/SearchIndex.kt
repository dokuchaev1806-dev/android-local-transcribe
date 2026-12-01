package dev.mtib.localtranscribe.core.search

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.Analysis
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.session.RecordingSession

data class SearchHit(
    val session: RecordingSession,
    val analysis: Analysis?,
)

/**
 * Local, dependency-free search over transcripts and their analyses: term counts weighted by where
 * they were found (summary and notes count more than the raw text). Good enough to pick the few
 * chunks worth showing to the model, and to answer "where did we talk about X" without a model.
 */
class SearchIndex(context: Context) {
    private val repository = RecordingRepository(context)
    private val analyses = AnalysisStore(context)

    fun search(query: String, limit: Int = 6): List<SearchHit> {
        val terms = query.lowercase()
            .split(NON_WORD)
            .filter { it.length >= MIN_TERM }
            .distinct()
        if (terms.isEmpty()) return emptyList()
        return repository.list()
            .mapNotNull { session ->
                val analysis = analyses.get(session.id)?.analysis
                val score = score(terms, session, analysis)
                if (score <= 0.0) null else Triple(session, analysis, score)
            }
            .sortedByDescending { it.third }
            .take(limit)
            .map { SearchHit(session = it.first, analysis = it.second) }
    }

    /** A readable window around the first match, for the sources list. */
    fun excerpt(session: RecordingSession, query: String, length: Int = 220): String {
        val text = session.transcript
        if (text.isBlank()) return ""
        val term = query.lowercase().split(NON_WORD).filter { it.length >= MIN_TERM }.firstOrNull()
        val at = if (term != null) text.lowercase().indexOf(term) else -1
        if (at < 0) return text.take(length).trim()
        val start = (at - length / 3).coerceAtLeast(0)
        return (if (start > 0) "…" else "") + text.substring(start, (start + length).coerceAtMost(text.length)).trim()
    }

    private fun score(terms: List<String>, session: RecordingSession, analysis: Analysis?): Double {
        val transcript = session.transcript.lowercase()
        val summary = analysis?.summary?.lowercase().orEmpty()
        val notes = buildString {
            analysis?.important?.forEach { append(it.lowercase()).append(' ') }
            analysis?.events?.forEach { append(it.lowercase()).append(' ') }
            analysis?.topics?.forEach { append(it.lowercase()).append(' ') }
            analysis?.facts?.forEach { append(it.text.lowercase()).append(' ') }
            analysis?.tasks?.forEach { append(it.text.lowercase()).append(' ') }
        }
        var score = 0.0
        for (term in terms) {
            score += countIn(transcript, term) * 1.0
            score += countIn(summary, term) * 3.0
            score += countIn(notes, term) * 2.0
        }
        return score
    }

    private fun countIn(text: String, term: String): Int {
        var count = 0
        var index = text.indexOf(term)
        while (index >= 0 && count < 20) {
            count++
            index = text.indexOf(term, index + term.length)
        }
        return count
    }

    private companion object {
        val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
        const val MIN_TERM = 3
    }
}
