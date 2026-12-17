package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.analysis.AnalysisRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnalysisRulesTest {
    private val good = """
        {"summary":"Проверка работы устройства","important":["Алиса ставит музыку"],
         "events":[],"tasks":[{"text":"Позвонить Шикостянычу","due":null,"dueAt":null}],
         "completed":[],"facts":[{"text":"У Никиты есть торговый робот","who":"Никита"}],
         "topics":["работа","дом"]}
    """.trimIndent()

    @Test
    fun parsesCleanJson() {
        val a = AnalysisRules.parseAnalysis(good)!!
        assertEquals("Проверка работы устройства", a.summary)
        assertEquals(listOf("Алиса ставит музыку"), a.important)
        assertEquals("Позвонить Шикостянычу", a.tasks.single().text)
        assertEquals("Никита", a.facts.single().who)
        assertEquals(listOf("работа", "дом"), a.topics)
    }

    @Test
    fun parsesJsonWrappedInProseAndFences() {
        val a = AnalysisRules.parseAnalysis("Вот разбор:\n```json\n$good\n```\nГотово.")
        assertEquals("Проверка работы устройства", a?.summary)
    }

    @Test
    fun parsesTruncatedJson() {
        val cut = good.substringBefore("\"completed\"")
        val a = AnalysisRules.parseAnalysis(cut)
        assertEquals("Проверка работы устройства", a?.summary)
        assertEquals(1, a?.tasks?.size)
        assertEquals("Позвонить Шикостянычу", a?.tasks?.single()?.text)
    }

    @Test
    fun parsesWhenCutInsideString() {
        val cut = good.substringBefore("топ").trimEnd().trimEnd(',')
        val a = AnalysisRules.parseAnalysis(cut)
        assertEquals("Проверка работы устройства", a?.summary)
    }

    @Test
    fun ignoresUnknownFields() {
        val a = AnalysisRules.parseAnalysis("""{"summary":"ок","something_new":42}""")
        assertEquals("ок", a?.summary)
    }

    @Test
    fun returnsNullForGarbage() {
        assertNull(AnalysisRules.parseAnalysis("Извините, не могу разобрать эту запись."))
        assertNull(AnalysisRules.parseAnalysis(""))
        assertNull(AnalysisRules.parseAnalysis("{{{{"))
        assertNull(AnalysisRules.parseAnalysis("[1,2,3]"))
    }

    @Test
    fun balanceClosesBracketsAndStrings() {
        assertEquals("{}", AnalysisRules.balanceJson("{"))
        assertEquals("""{"a":"b"}""", AnalysisRules.balanceJson("""{"a":"b"""))
        assertEquals("""{"a":[1,2]}""", AnalysisRules.balanceJson("""{"a":[1,2"""))
    }

    @Test
    fun parseLinesReadsLinesArray() {
        val lines = AnalysisRules.parseLines("""{"lines":["строка один","строка два"]}""")
        assertEquals(listOf("строка один", "строка два"), lines)
    }

    @Test
    fun parseLinesHandlesFencesAndMissingKey() {
        assertEquals(listOf("а"), AnalysisRules.parseLines("```json\n{\"lines\":[\"а\"]}\n```"))
        assertNull(AnalysisRules.parseLines("никакого json тут нет"))
        assertEquals(emptyList<String>(), AnalysisRules.parseLines("{}"))
    }
}
