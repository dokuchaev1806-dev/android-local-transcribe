package dev.mtib.localtranscribe.core.agent

import android.content.Context
import dev.mtib.localtranscribe.core.export.DownloadPublisher
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class BacklogItem(
    val id: Int,
    val text: String,
    val at: Long,
    val done: Boolean = false,
)

/**
 * The improvement journal: what the user asked to change in the app itself, as said to Jarvis.
 * Published as `Download/Запись/доработки.md` so the assistant can read it on command, and marked
 * done by voice once implemented.
 */
class BacklogStore(context: Context) {
    private val app = context.applicationContext
    private val file = File(app.filesDir, "backlog.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    @Synchronized
    fun all(): List<BacklogItem> = read()

    @Synchronized
    fun add(text: String): BacklogItem {
        val items = read().toMutableList()
        val item = BacklogItem(
            id = (items.maxOfOrNull { it.id } ?: 0) + 1,
            text = text.trim(),
            at = System.currentTimeMillis(),
        )
        items.add(item)
        write(items)
        DownloadPublisher.appendLine(app, JOURNAL, "- [ ] ${item.id}. ${item.text} · ${stamp(item.at)}")
        return item
    }

    @Synchronized
    fun markDone(id: Int): Boolean {
        val items = read().toMutableList()
        val index = items.indexOfFirst { it.id == id }
        if (index < 0) return false
        items[index] = items[index].copy(done = true)
        write(items)
        DownloadPublisher.appendLine(
            app, JOURNAL,
            "- [x] ${items[index].id}. ${items[index].text} · отмечено ${stamp(System.currentTimeMillis())}",
        )
        return true
    }

    fun openCount(): Int = all().count { !it.done }

    fun render(now: Long = System.currentTimeMillis()): String {
        val items = all()
        val out = StringBuilder()
        out.appendLine("# Доработки")
        out.appendLine()
        out.appendLine("Обновлено: ${stamp(now)}. Открытых: ${items.count { !it.done }}.")
        out.appendLine()
        val open = items.filter { !it.done }
        if (open.isNotEmpty()) {
            open.forEach { out.appendLine("- [ ] ${it.id}. ${it.text} · ${stamp(it.at)}") }
            out.appendLine()
        }
        val done = items.filter { it.done }
        if (done.isNotEmpty()) {
            out.appendLine("## Сделано")
            done.forEach { out.appendLine("- [x] ${it.id}. ${it.text} · ${stamp(it.at)}") }
            out.appendLine()
        }
        if (items.isEmpty()) out.appendLine("Пока пусто.")
        return out.toString()
    }

    private fun read(): List<BacklogItem> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString(Serializer, file.readText()) }.getOrDefault(emptyList())
    }

    private fun write(items: List<BacklogItem>) {
        file.writeText(json.encodeToString(Serializer, items))
    }

    private fun stamp(epochMs: Long): String =
        SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(epochMs))

    private companion object {
        val Serializer = ListSerializer(BacklogItem.serializer())
        const val JOURNAL = "журнал-доработок.md"
    }
}
