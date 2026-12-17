package dev.mtib.localtranscribe.core.memory

import dev.mtib.localtranscribe.core.analysis.MemoryFact

/**
 * Pure rules of the memory: normalized key, merging repeats, the size limit and forgetting one
 * person. Kept free of Android so the rules can be tested in CI.
 */
object MemoryRules {
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    const val MIN_FACT_LENGTH = 8
    const val MAX_KEY_CHARS = 140
    const val MAX_ENTRIES = 300
    const val MAX_SOURCES = 10

    fun key(text: String): String = text.lowercase()
        .replace(NON_WORD, " ")
        .trim()
        .take(MAX_KEY_CHARS)

    /**
     * Merges [facts] into [entries] and trims to the newest [MAX_ENTRIES]. Returns the new list
     * (newest lastSeen first, as [MemoryStore.add] has always written it) and how many were new.
     */
    fun merge(
        entries: List<MemoryEntry>,
        facts: List<MemoryFact>,
        sourceId: String,
        at: Long,
    ): Pair<List<MemoryEntry>, Int> {
        if (facts.isEmpty()) return entries to 0
        val copy = entries.toMutableList()
        var added = 0
        for (fact in facts) {
            val text = fact.text.trim()
            if (text.length < MIN_FACT_LENGTH) continue
            val key = key(text)
            val position = copy.indexOfFirst { key(it.text) == key }
            if (position >= 0) {
                val existing = copy[position]
                copy[position] = existing.copy(
                    lastSeen = at,
                    mentions = existing.mentions + 1,
                    sources = (existing.sources + sourceId).distinct().takeLast(MAX_SOURCES),
                )
            } else {
                copy.add(
                    MemoryEntry(
                        text = text,
                        who = fact.who?.trim()?.takeIf { it.isNotBlank() },
                        firstSeen = at,
                        lastSeen = at,
                        mentions = 1,
                        sources = listOf(sourceId),
                    ),
                )
                added++
            }
        }
        return copy.sortedByDescending { it.lastSeen }.take(MAX_ENTRIES) to added
    }

    /** Drops every entry whose person matches [who] case-insensitively; blank removes nothing. */
    fun forget(entries: List<MemoryEntry>, who: String): List<MemoryEntry> {
        val name = who.trim()
        if (name.isBlank()) return entries
        return entries.filterNot { it.who?.equals(name, true) == true }
    }
}
