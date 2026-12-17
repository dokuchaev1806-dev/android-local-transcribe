package dev.mtib.localtranscribe

import dev.mtib.localtranscribe.core.analysis.MemoryFact
import dev.mtib.localtranscribe.core.memory.MemoryEntry
import dev.mtib.localtranscribe.core.memory.MemoryRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRulesTest {
    private fun fact(text: String, who: String? = null) = MemoryFact(text = text, who = who)

    @Test
    fun mergeAddsNewFactsNewestFirst() {
        val (entries, added) = MemoryRules.merge(
            entries = emptyList(),
            facts = listOf(fact("У Никиты есть торговый робот"), fact("Работает на монтаже плит")),
            sourceId = "rec-1",
            at = 100L,
        )
        assertEquals(2, added)
        assertEquals(2, entries.size)
        assertTrue(entries.all { it.mentions == 1 && it.sources == listOf("rec-1") && it.firstSeen == 100L })
    }

    @Test
    fun mergeCountsRepeatsByNormalizedKey() {
        val first = MemoryRules.merge(
            emptyList(),
            listOf(fact("У Никиты есть торговый робот", "Никита")),
            "rec-1",
            100L,
        ).first
        val (second, added) = MemoryRules.merge(
            first,
            listOf(fact("у никиты есть ТОРГОВЫЙ робот!")),
            "rec-2",
            200L,
        )
        assertEquals(0, added)
        assertEquals(1, second.size)
        assertEquals(2, second[0].mentions)
        assertEquals(100L, second[0].firstSeen)
        assertEquals(200L, second[0].lastSeen)
        assertEquals(listOf("rec-1", "rec-2"), second[0].sources)
    }

    @Test
    fun mergeSkipsTooShortFactsAndKeepsWho() {
        val (entries, added) = MemoryRules.merge(
            emptyList(),
            listOf(fact("да"), fact("  "), fact("Поездка через Краснодар", "  Максим ")),
            "rec-1",
            5L,
        )
        assertEquals(1, added)
        assertEquals("Максим", entries[0].who)
    }

    @Test
    fun mergeKeepsSourcesDistinctAndBounded() {
        var entries = emptyList<MemoryEntry>()
        for (i in 1..15) {
            entries = MemoryRules.merge(
                entries,
                listOf(fact("Ходит на тренировки по боксу")),
                sourceId = if (i % 2 == 0) "rec-a" else "rec-b",
                at = i.toLong(),
            ).first
        }
        assertEquals(1, entries.size)
        assertEquals(15, entries[0].mentions)
        assertEquals(listOf("rec-b", "rec-a"), entries[0].sources)
    }

    @Test
    fun mergeDropsOldestBeyondLimit() {
        var entries = emptyList<MemoryEntry>()
        for (i in 1..305) {
            entries = MemoryRules.merge(
                entries,
                listOf(fact("Событие номер $i из прошлого")),
                "rec-$i",
                i.toLong(),
            ).first
        }
        assertEquals(MemoryRules.MAX_ENTRIES, entries.size)
        assertEquals(305L, entries.first().lastSeen)
        assertEquals(6L, entries.last().lastSeen)
    }

    @Test
    fun mergeWithNoFactsLeavesEntriesUntouched() {
        val entries = listOf(MemoryEntry(text = "У Никиты есть торговый робот", who = "Никита"))
        val (same, added) = MemoryRules.merge(entries, emptyList(), "rec", 10L)
        assertEquals(entries, same)
        assertEquals(0, added)
    }

    @Test
    fun forgetRemovesOnlyThatPersonCaseInsensitively() {
        val entries = listOf(
            MemoryEntry(text = "У Никиты есть торговый робот", who = "Никита"),
            MemoryEntry(text = "Ездил в Краснодар", who = "максим"),
            MemoryEntry(text = "Любит кофе"),
        )
        assertEquals(
            listOf("У Никиты есть торговый робот", "Любит кофе"),
            MemoryRules.forget(entries, "Максим").map { it.text },
        )
        assertEquals(entries, MemoryRules.forget(entries, "  "))
    }
}
