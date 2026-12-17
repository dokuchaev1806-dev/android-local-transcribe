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
        val terms = SearchRules.terms(query)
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
    fun excerpt(session: RecordingSession, query: String, length: Int = 220): String =
        SearchRules.excerpt(session.transcript, query, length)

    private fun score(terms: List<String>, session: RecordingSession, analysis: Analysis?): Double {
        val notes = buildString {
            analysis?.important?.forEach { append(it.lowercase()).append(' ') }
            analysis?.events?.forEach { append(it.lowercase()).append(' ') }
            analysis?.topics?.forEach { append(it.lowercase()).append(' ') }
            analysis?.facts?.forEach { append(it.text.lowercase()).append(' ') }
            analysis?.tasks?.forEach { append(it.text.lowercase()).append(' ') }
        }
        return SearchRules.score(terms, session.transcript, analysis?.summary.orEmpty(), notes)
    }
}
