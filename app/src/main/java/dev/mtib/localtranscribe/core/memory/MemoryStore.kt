package dev.mtib.localtranscribe.core.memory

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.MemoryFact
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class MemoryEntry(
    val text: String,
    val who: String? = null,
    val firstSeen: Long = 0L,
    val lastSeen: Long = 0L,
    val mentions: Int = 1,
    val sources: List<String> = emptyList(),
)

/**
 * Durable facts extracted from recordings: people, agreements, numbers, standing details. Repeated
 * facts are merged by a normalized key so a thing said five times stays one line with a count.
 * The newest [MemoryRules.MAX_ENTRIES] survive; the oldest are dropped first.
 */
class MemoryStore(context: Context) {
    private val file = File(context.filesDir, "memory.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    @Synchronized
    fun entries(): List<MemoryEntry> = read().sortedBy { it.firstSeen }

    /** Merges [facts] into memory; returns how many facts were genuinely new. */
    @Synchronized
    fun add(facts: List<MemoryFact>, sourceId: String, at: Long = System.currentTimeMillis()): Int {
        val (entries, added) = MemoryRules.merge(read(), facts, sourceId, at)
        if (facts.isNotEmpty()) write(entries)
        return added
    }

    /** Removes every fact about one person; returns how many lines were dropped. */
    @Synchronized
    fun forget(who: String): Int {
        val entries = read()
        val kept = MemoryRules.forget(entries, who)
        val removed = entries.size - kept.size
        if (removed > 0) write(kept)
        return removed
    }

    /** Recent facts to show the model, so it doesn't re-learn what is already known. */
    fun recentForPrompt(limit: Int = 40): List<String> =
        entries().sortedByDescending { it.lastSeen }.take(limit).map { it.text }

    /** Markdown rendering for the exported memory file. */
    fun render(now: Long = System.currentTimeMillis()): String {
        val all = entries()
        val when_ = SimpleDateFormat("d MMMM yyyy, HH:mm", Locale.getDefault()).format(Date(now))
        val builder = StringBuilder()
        builder.appendLine("# Память")
        builder.appendLine()
        builder.appendLine("Обновлено: $when_. Фактов: ${all.size}.")
        builder.appendLine()
        if (all.isEmpty()) {
            builder.appendLine("Пока ничего не запомнено.")
            return builder.toString()
        }
        val named = all.filter { it.who != null }.groupBy { it.who!! }
        for ((who, facts) in named.entries.sortedBy { it.key }) {
            builder.appendLine("## $who")
            facts.sortedBy { it.firstSeen }.forEach { builder.appendLine(line(it)) }
            builder.appendLine()
        }
        val general = all.filter { it.who == null }
        if (general.isNotEmpty()) {
            builder.appendLine("## Общее")
            general.sortedBy { it.firstSeen }.forEach { builder.appendLine(line(it)) }
            builder.appendLine()
        }
        return builder.toString()
    }

    private fun line(entry: MemoryEntry): String {
        val repeat = if (entry.mentions > 1) " · упоминалось ${entry.mentions} раз" else ""
        val since = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(entry.firstSeen))
        return "- ${entry.text}$repeat · с $since"
    }

    private fun read(): List<MemoryEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer, file.readText())
        }.getOrDefault(emptyList())
    }

    private fun write(entries: List<MemoryEntry>) {
        file.writeText(json.encodeToString(ListSerializer, entries))
    }

    private companion object {
        val ListSerializer = kotlinx.serialization.builtins.ListSerializer(MemoryEntry.serializer())
    }
}
