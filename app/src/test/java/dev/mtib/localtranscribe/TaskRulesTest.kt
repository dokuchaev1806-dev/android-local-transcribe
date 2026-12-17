package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.tasks.TaskEntry
import dev.mtib.localtranscribe.core.tasks.TaskRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRulesTest {
    private fun task(text: String, done: Boolean = false) = TaskEntry(
        key = TaskRules.key(text),
        text = text,
        done = done,
    )

    @Test
    fun keyIgnoresCaseAndPunctuation() {
        assertEquals("позвонить шикостянычу", TaskRules.key("Позвонить Шикостянычу!"))
        assertEquals(TaskRules.key("Приехать с документами"), TaskRules.key("  приехать   с ДОКУМЕНТАМИ..."))
    }

    @Test
    fun keyIsCapped() {
        val long = "позвонить " + "очень ".repeat(60)
        assertTrue(TaskRules.key(long).length <= TaskRules.MAX_KEY_CHARS)
    }

    @Test
    fun phraseClosesTaskByContainmentEitherWay() {
        val key = TaskRules.key("позвонить шикостянычу и рассказать о результате")
        assertTrue(TaskRules.matches(key, "позвонить шикостянычу"))
        assertTrue(TaskRules.matches(TaskRules.key("позвонить шикостянычу"), "позвонить шикостянычу и рассказать о результате"))
    }

    @Test
    fun shortPhraseDoesNotCloseAnything() {
        val key = TaskRules.key("позвонить шикостянычу")
        assertFalse(TaskRules.matches(key, "да"))
        assertFalse(TaskRules.matches(key, "позвонил"))
    }

    @Test
    fun applyCompletionsMarksOnlyFirstMatchingOpenTask() {
        val items = listOf(
            task("позвонить шикостянычу"),
            task("позвонить шикостянычу"),
            task("доделать мелкие вопросы"),
        )
        val (after, changed) = TaskRules.applyCompletions(items, listOf("позвонить шикостянычу"))
        assertTrue(after[0].done)
        assertFalse(after[1].done)
        assertFalse(after[2].done)
        assertEquals(listOf("позвонить шикостянычу"), changed)
    }

    @Test
    fun applyCompletionsIgnoresAlreadyDoneAndUnknown() {
        val items = listOf(task("позвонить шикостянычу", done = true), task("доделать вопросы"))
        val (after, changed) = TaskRules.applyCompletions(items, listOf("позвонил шикостянычу", "что-то совсем другое"))
        assertEquals(items, after)
        assertTrue(changed.isEmpty())
        val (same, none) = TaskRules.applyCompletions(items, emptyList())
        assertEquals(items, same)
        assertTrue(none.isEmpty())
    }

    @Test
    fun forgetMatchesTextCaseInsensitively() {
        val items = listOf(task("Позвонить Шикостянычу"), task("Приехать с документами"))
        val left = TaskRules.forget(items, "шикостянычу")
        assertEquals(listOf("приехать с документами"), left.map { it.key })
        assertEquals(items, TaskRules.forget(items, "   "))
    }

    @Test
    fun freshDropsTasksAlreadyKnownAndRepeatsWithinBatch() {
        val current = listOf(task("позвонить шикостянычу"))
        val incoming = listOf(
            task("Позвонить Шикостянычу!"),
            task("приехать с документами"),
            task("Приехать с документами."),
            task("доделать вопросы"),
        )
        val added = TaskRules.fresh(current, incoming)
        assertEquals(listOf("приехать с документами", "доделать вопросы"), added.map { it.key })
    }
}
