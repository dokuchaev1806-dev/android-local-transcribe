package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.asr.AsrTextRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrTextRulesTest {
    @Test
    fun latinShareCountsWords() {
        assertEquals(0.0, AsrTextRules.latinShare("Это тест"), 0.0001)
        assertEquals(1.0, AsrTextRules.latinShare("hello world"), 0.0001)
        assertEquals(0.5, AsrTextRules.latinShare("привет world"), 0.0001)
        assertEquals(0.0, AsrTextRules.latinShare(""), 0.0001)
    }

    @Test
    fun wordCountIgnoresShortPieces() {
        assertEquals(2, AsrTextRules.wordCount("привет, мир!"))
        assertEquals(0, AsrTextRules.wordCount("я и а"))
    }

    @Test
    fun russianParakeetIsKept() {
        assertEquals("Привет, как дела", AsrTextRules.pickText("Привет, как дела", "Привет как дела"))
    }

    @Test
    fun englishDriftIsReplacedByRussianVoice() {
        assertEquals("Это тест", AsrTextRules.pickText("This is a test", "Это тест"))
    }

    @Test
    fun shortRussianAlternativeDoesNotReplaceLongEnglish() {
        val chosen = AsrTextRules.pickText("This is a test of the system", "Да")
        assertTrue("не должен брать огрызок: $chosen", chosen.contains("test"))
    }

    @Test
    fun cleanupDropsStrayLatinFragments() {
        assertEquals("это тест", AsrTextRules.cleanup("Mm, это тест Th."))
        assertEquals("включи TV", AsrTextRules.cleanup("Mm включи TV Th"))
    }

    @Test
    fun cleanupKeepsNormalLatinWords() {
        assertEquals("включи YouTube", AsrTextRules.cleanup("включи YouTube"))
        assertEquals("ok, работает", AsrTextRules.cleanup("Mm ok, работает"))
    }

    @Test
    fun blankPrimaryTakesAlternative() {
        assertEquals("привет", AsrTextRules.pickText("", "привет"))
        assertEquals("Mm привет", AsrTextRules.pickText("Mm привет", ""))
    }
}
