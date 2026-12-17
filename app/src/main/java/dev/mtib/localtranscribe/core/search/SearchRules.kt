package dev.mtib.localtranscribe.core.search

/**
 * Pure scoring rules behind the local search: which words count, how heavily each place weighs and
 * where to cut the excerpt that is shown next to a hit.
 */
object SearchRules {
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    const val MIN_TERM = 3

    fun terms(query: String): List<String> = query.lowercase()
        .split(NON_WORD)
        .filter { it.length >= MIN_TERM }
        .distinct()

    fun score(terms: List<String>, transcript: String, summary: String, notes: String): Double {
        var score = 0.0
        for (term in terms) {
            score += countIn(transcript.lowercase(), term) * 1.0
            score += countIn(summary.lowercase(), term) * 3.0
            score += countIn(notes.lowercase(), term) * 2.0
        }
        return score
    }

    fun countIn(text: String, term: String): Int {
        var count = 0
        var index = text.indexOf(term)
        while (index >= 0 && count < 20) {
            count++
            index = text.indexOf(term, index + term.length)
        }
        return count
    }

    fun excerpt(text: String, query: String, length: Int = 220): String {
        if (text.isBlank()) return ""
        val term = terms(query).firstOrNull()
        val at = if (term != null) text.lowercase().indexOf(term) else -1
        if (at < 0) return text.take(length).trim()
        val start = (at - length / 3).coerceAtLeast(0)
        return (if (start > 0) "…" else "") + text.substring(start, (start + length).coerceAtMost(text.length)).trim()
    }
}
