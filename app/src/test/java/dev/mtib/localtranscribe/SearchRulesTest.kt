package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.post.Clock
import dev.mtib.localtranscribe.core.search.SearchRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchRulesTest {
    @Test
    fun termsLowercasesDropsShortAndDuplicates() {
        assertEquals(listOf("максим", "позвонить", "макс"), SearchRules.terms("Максим, позвонить макс им максим"))
        assertEquals(emptyList<String>(), SearchRules.terms("ок я"))
        assertEquals(emptyList<String>(), SearchRules.terms("  ... "))
    }

    @Test
    fun summaryWeighsMoreThanTranscript() {
        val terms = SearchRules.terms("максим")
        val inTranscript = SearchRules.score(terms, "максим звонил", "", "")
        val inSummary = SearchRules.score(terms, "", "максим звонил", "")
        val inNotes = SearchRules.score(terms, "", "", "максим звонил")
        assertTrue(inSummary > inNotes)
        assertTrue(inNotes > inTranscript)
    }

    @Test
    fun countsAreCappedPerTerm() {
        val twenty = "слово ".repeat(30)
        assertEquals(20, SearchRules.countIn(twenty, "слово"))
        assertEquals(0, SearchRules.countIn(twenty, "другое"))
    }

    @Test
    fun excerptShowsWindowAroundMatch() {
        val text = "а".repeat(300) + " максим приехал " + "б".repeat(300)
        val excerpt = SearchRules.excerpt(text, "максим", 120)
        assertTrue(excerpt.contains("максим приехал"))
        assertTrue(excerpt.startsWith("…"))
    }

    @Test
    fun excerptWithoutMatchIsTheBeginning() {
        assertEquals("первые слова", SearchRules.excerpt("первые слова", "другое", 120))
        assertEquals("", SearchRules.excerpt("", "максим"))
    }

    @Test
    fun clockFormatsMinutesAndHours() {
        assertEquals("00:00", Clock.stamp(0))
        assertEquals("00:05", Clock.stamp(5 * 16000L))
        assertEquals("59:59", Clock.stamp(59 * 60 * 16000L + 59 * 16000L))
        assertEquals("1:00:00", Clock.stamp(3600 * 16000L))
        assertEquals("2:03:04", Clock.stamp((2 * 3600 + 3 * 60 + 4) * 16000L))
    }
}
