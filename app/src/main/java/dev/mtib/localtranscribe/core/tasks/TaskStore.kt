package dev.mtib.localtranscribe.core.tasks

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.session.RecordingRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A promise or errand pulled out of a recording; done-state lives here, not in the analysis. */
@Serializable
data class TaskEntry(
    val key: String,
    val text: String,
    val due: String? = null,
    val dueAt: Long? = null,
    val sourceId: String = "",
    val createdAt: Long = 0L,
    val done: Boolean = false,
)

/**
 * The task ledger: tasks from every analysis, deduplicated by normalized text, with the user's
 * done-flags kept across re-analysis. [sync] is idempotent and cheap enough to run after each batch.
 */
class TaskStore(context: Context) {
    private val app = context.applicationContext
    private val file = File(app.filesDir, "tasks.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    @Synchronized
    fun all(): List<TaskEntry> = read()

    /** Normalized key for a task text; used to match speech like "уже отправил" to a task. */
    fun keyOf(text: String): String = key(text)

    fun openTexts(limit: Int = 40): List<String> =
        all().filter { !it.done }.sortedByDescending { it.createdAt }.take(limit).map { it.text }

    fun doneMap(): Map<String, Boolean> = all().associate { it.key to it.done }

    /** Marks tasks that this conversation reports as finished; returns the keys that changed. */
    @Synchronized
    fun applyCompletions(completed: List<String>): List<String> {
        if (completed.isEmpty()) return emptyList()
        val items = read().toMutableList()
        val changed = mutableListOf<String>()
        for (phrase in completed) {
            val needle = key(phrase)
            if (needle.length < MIN_MATCH) continue
            val position = items.indexOfFirst { task ->
                !task.done && task.key.length >= MIN_MATCH &&
                    (task.key == needle || task.key.contains(needle) || needle.contains(task.key))
            }
            if (position >= 0) {
                items[position] = items[position].copy(done = true)
                changed += items[position].key
            }
        }
        if (changed.isNotEmpty()) write(items)
        return changed
    }

    /** Pulls tasks out of analyses that aren't in the ledger yet; returns how many were new. */
    @Synchronized
    fun sync(): Int {
        val repository = RecordingRepository(app)
        val analyses = AnalysisStore(app)
        val current = read().toMutableList()
        var added = 0
        for (session in repository.list()) {
            val analysis = analyses.get(session.id)?.analysis ?: continue
            for (task in analysis.tasks) {
                val text = task.text.trim()
                if (text.length < MIN_TEXT) continue
                val key = key(text)
                if (current.any { it.key == key }) continue
                current.add(
                    TaskEntry(
                        key = key,
                        text = text,
                        due = task.due,
                        dueAt = task.dueAt,
                        sourceId = session.id,
                        createdAt = session.meta.createdAt,
                    ),
                )
                added++
            }
        }
        if (added > 0) write(current)
        return added
    }

    /** Drops tasks that mention [needle]; returns how many were removed. */
    @Synchronized
    fun forget(needle: String): Int {
        val text = needle.trim().lowercase()
        if (text.isBlank()) return 0
        val items = read()
        val kept = items.filterNot { it.text.lowercase().contains(text) }
        val removed = items.size - kept.size
        if (removed > 0) write(kept)
        return removed
    }

    @Synchronized
    fun setDone(key: String, done: Boolean) {
        write(read().map { if (it.key == key) it.copy(done = done) else it })
    }

    /** Adds a task dictated to the agent; returns false when the same task is already known. */
    @Synchronized
    fun add(text: String, due: String?, dueAt: Long?, sourceId: String = "agent"): Boolean {
        val cleaned = text.trim()
        if (cleaned.length < MIN_TEXT) return false
        val key = key(cleaned)
        val current = read()
        if (current.any { it.key == key }) return false
        current.toMutableList().let { items ->
            items.add(
                TaskEntry(
                    key = key,
                    text = cleaned,
                    due = due,
                    dueAt = dueAt,
                    sourceId = sourceId,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            write(items)
        }
        return true
    }

    /** Markdown for Download/Запись/задачи.md. */
    fun render(now: Long = System.currentTimeMillis()): String {
        val tasks = all()
        val withDue = tasks.filter { !it.done && it.dueAt != null }.sortedBy { it.dueAt }
        val noDue = tasks.filter { !it.done && it.dueAt == null }.sortedByDescending { it.createdAt }
        val done = tasks.filter { it.done }.sortedByDescending { it.createdAt }.take(50)
        val out = StringBuilder()
        out.appendLine("# Задачи")
        out.appendLine()
        out.appendLine("Обновлено: ${stamp(now)}. Открытых: ${withDue.size + noDue.size}.")
        out.appendLine()
        if (withDue.isNotEmpty()) {
            out.appendLine("## Со сроком")
            withDue.forEach { out.appendLine("- [ ] ${it.text}" + (it.dueAt?.let { at -> " — ${stamp(at)}" } ?: "")) }
            out.appendLine()
        }
        if (noDue.isNotEmpty()) {
            out.appendLine("## Без срока")
            noDue.forEach { out.appendLine("- [ ] ${it.text}") }
            out.appendLine()
        }
        if (done.isNotEmpty()) {
            out.appendLine("## Сделано")
            done.forEach { out.appendLine("- [x] ${it.text}") }
            out.appendLine()
        }
        if (withDue.isEmpty() && noDue.isEmpty() && done.isEmpty()) out.appendLine("Пока задач нет.")
        return out.toString()
    }

    private fun read(): List<TaskEntry> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString(Serializer, file.readText()) }.getOrDefault(emptyList())
    }

    private fun write(tasks: List<TaskEntry>) {
        file.writeText(json.encodeToString(Serializer, tasks))
    }

    private fun key(text: String): String = text.lowercase()
        .replace(NON_WORD, " ")
        .trim()
        .take(MAX_KEY_CHARS)

    private fun stamp(epochMs: Long): String =
        SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(epochMs))

    private companion object {
        val Serializer = ListSerializer(TaskEntry.serializer())
        val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
        const val MIN_TEXT = 4
        const val MIN_MATCH = 6
        const val MAX_KEY_CHARS = 140
    }
}
