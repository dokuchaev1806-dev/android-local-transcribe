package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.agent.WakeRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeRulesTest {
    @Test
    fun speaksNameWithoutPrefix() {
        val names = listOf(
            "джарвис", "Джарвис", "джарвиз", "джарвисс", "джарви",
            "джервис", "жарвис", "жарвиз", "jarvis", "Jarvis",
        )
        for (name in names) {
            val hit = WakeRules.findName("$name, который час")
            assertNotNull("не узнано имя: $name", hit)
            assertEquals("имя: $name", 0, hit!!.first)
        }
    }

    @Test
    fun speaksNameWithPolitePrefix() {
        for (phrase in listOf("эй, джарвис, что там", "привет джарвис", "окей джарвис", "хей джарвис")) {
            val hit = WakeRules.findName(phrase)
            assertNotNull("не узнано: $phrase", hit)
            assertEquals("префикс: $phrase", 0, hit!!.first)
        }
    }

    @Test
    fun recognisesNameInsideSentenceAndFindsCommandAfterIt() {
        val text = "слушай джарвис поставь задачу"
        val hit = WakeRules.findName(text)!!
        val command = text.substring(hit.last + 1).trim { it in ",.!? " }
        assertEquals("поставь задачу", command)
    }

    @Test
    fun toleratesASmallMistakeInTheName() {
        assertNotNull(WakeRules.findName("джарвиас, ты тут"))
        assertNotNull(WakeRules.findName("тарвис, ты тут"))
    }

    @Test
    fun ordinaryWordsAreNotTheName() {
        val ordinary = listOf("жарко", "пожар", "джентльмен", "арка", "привет", "как дела")
        for (phrase in ordinary) {
            assertNull("ложное пробуждение на: $phrase", WakeRules.findName(phrase))
        }
    }

    @Test
    fun searchesFromTheGivenPosition() {
        val text = "джарвис привет джарвис"
        assertEquals(0, WakeRules.findName(text, 0)!!.first)
        // «привет джарвис» целиком — тоже пробуждение, поэтому с единицы оно находится раньше
        assertEquals(8, WakeRules.findName(text, 1)!!.first)
        assertNull(WakeRules.findName(text, text.length))
        assertNull(WakeRules.findName(text, -1))
    }

    @Test
    fun interruptionWordsAreRecognised() {
        for (phrase in listOf("стоп", "Стоп, хватит", "подожди", "замолчи", "тихо", "отмена", "не надо", "stop")) {
            assertTrue("не перебивает: $phrase", WakeRules.hasInterrupt(phrase))
        }
    }

    @Test
    fun ordinarySpeechIsNotInterruption() {
        for (phrase in listOf("давай продолжим", "расскажи про остановку", "поставь задачу", "продолжай")) {
            assertFalse("ложное перебивание: $phrase", WakeRules.hasInterrupt(phrase))
        }
    }

    @Test
    fun ownSpeechComingBackIsEcho() {
        val spoken = "Всё в порядке, работаю. Записей сегодня пока мало."
        assertTrue(WakeRules.isEcho("всё в порядке работаю записей сегодня пока мало", spoken))
        assertTrue(WakeRules.isEcho("Записей сегодня пока мало", spoken))
    }

    @Test
    fun realQuestionIsNotEcho() {
        val spoken = "Всё в порядке, работаю. Записей сегодня пока мало."
        assertFalse(WakeRules.isEcho("поставь задачу позвонить маме", spoken))
    }

    @Test
    fun interruptionAlwaysPassesEchoFilter() {
        assertFalse(WakeRules.isEcho("стоп", "Сейчас всё скажу, стоп не надо"))
    }

    @Test
    fun nothingSpokenMeansNothingIsEcho() {
        assertFalse(WakeRules.isEcho("что-нибудь", ""))
        assertTrue(WakeRules.isEcho("...", "Сейчас всё скажу"))
    }
}
