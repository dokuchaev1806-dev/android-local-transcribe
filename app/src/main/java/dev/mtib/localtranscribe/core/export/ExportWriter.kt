package dev.mtib.localtranscribe.core.export

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import dev.mtib.localtranscribe.core.analysis.Analysis
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.memory.MemoryStore
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.session.RecordingSession
import dev.mtib.localtranscribe.core.tasks.TaskStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Publishes what the app knows as plain files under Download/Запись so a person — or an assistant
 * with access to the phone's storage — can read it without going through the app:
 *
 *  - `memory.md`         durable facts, grouped by person
 *  - `2026-12-01.md`     one day: chunks with summary, important, events, tasks, topics, people
 *  - `расшифровки/ГГГГ-ММ-ДД.txt` raw transcripts, appended once per recording (never rewritten)
 *  - `index.json`        machine-readable index of days and chunks
 */
object ExportWriter {
    const val FOLDER = "Download/Запись"
    private const val RELATIVE_DIR = "$FOLDER/"
    private const val TRANSCRIPT_DIR = "$FOLDER/расшифровки/"
    private const val MAX_DAYS = 60
    private const val MARKER = "exported.txt"

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    /** Rewrites the day files, memory and index, and appends any transcript not yet published. */
    @Synchronized
    fun exportAll(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val app = context.applicationContext
        val repository = RecordingRepository(app)
        val analyses = AnalysisStore(app)
        val memory = MemoryStore(app)

        write(app, RELATIVE_DIR, "memory.md", "text/markdown", memory.render())
        write(app, RELATIVE_DIR, "задачи.md", "text/markdown", TaskStore(app).render())

        val sessions = repository.list()
        val groups = sessions
            .groupBy { startOfDay(it.meta.createdAt) }
            .entries
            .sortedByDescending { it.key }
            .take(MAX_DAYS)

        for ((day, daySessions) in groups) {
            write(app, RELATIVE_DIR, "${dateKey(day)}.md", "text/markdown", renderDay(day, daySessions, analyses))
        }
        for (session in sessions) {
            appendTranscript(app, repository, session)
        }
        write(app, RELATIVE_DIR, "index.json", "application/json", renderIndex(groups, analyses))
    }

    private fun renderDay(day: Long, sessions: List<RecordingSession>, analyses: AnalysisStore): String {
        val ordered = sessions.sortedBy { it.meta.createdAt }
        val total = ordered.sumOf { it.meta.durationMs }
        val out = StringBuilder()
        out.appendLine("# ${dayTitle(day)}")
        out.appendLine()
        out.appendLine("Всего: ${span(total)}, фрагментов: ${ordered.size}.")
        out.appendLine()
        for (session in ordered) {
            val analysis = analyses.get(session.id)?.analysis
            out.appendLine("## ${clock(session.meta.createdAt)} — ${span(session.meta.durationMs)}")
            if (analysis == null) {
                out.appendLine("_(разбор ещё не готов)_")
            } else {
                renderAnalysis(out, analysis)
            }
            out.appendLine()
            out.appendLine("---")
            out.appendLine()
        }
        return out.toString()
    }

    private fun renderAnalysis(out: StringBuilder, analysis: Analysis) {
        if (analysis.summary.isNotBlank()) out.appendLine("**О чём:** ${analysis.summary}")
        listBlock(out, "Важное", analysis.important)
        listBlock(out, "События", analysis.events)
        if (analysis.tasks.isNotEmpty()) {
            out.appendLine("**Задачи:**")
            analysis.tasks.forEach { task ->
                val due = task.due?.takeIf { it.isNotBlank() }
                out.appendLine("- [ ] ${task.text}" + if (due != null) " — $due" else "")
            }
        }
        if (analysis.topics.isNotEmpty()) out.appendLine("**Темы:** " + analysis.topics.joinToString(", "))
        val people = analysis.facts.mapNotNull { it.who }.filter { it.isNotBlank() }.distinct()
        if (people.isNotEmpty()) out.appendLine("**Люди:** " + people.joinToString(", "))
    }

    private fun listBlock(out: StringBuilder, title: String, items: List<String>) {
        if (items.isEmpty()) return
        out.appendLine("**$title:**")
        items.forEach { out.appendLine("- $it") }
    }

    private fun appendTranscript(context: Context, repository: RecordingRepository, session: RecordingSession) {
        if (session.transcript.isBlank()) return
        val marker = File(repository.sessionDir(session.id), MARKER)
        if (marker.exists()) return
        val text = StringBuilder()
        text.appendLine("## ${clock(session.meta.createdAt)} — ${span(session.meta.durationMs)}")
        text.appendLine(session.transcript.trim())
        text.appendLine()
        text.appendLine()
        append(context, TRANSCRIPT_DIR, "${dateKey(session.meta.createdAt)}.txt", "text/plain", text.toString())
        marker.writeText(System.currentTimeMillis().toString())
    }

    private fun renderIndex(
        groups: List<Map.Entry<Long, List<RecordingSession>>>,
        analyses: AnalysisStore,
    ): String {
        val days = groups.map { (day, sessions) ->
            IndexDay(
                date = dateKey(day),
                file = "$FOLDER/${dateKey(day)}.md",
                transcript = "$TRANSCRIPT_DIR${dateKey(day)}.txt",
                totalMs = sessions.sumOf { it.meta.durationMs },
                chunks = sessions.sortedBy { it.meta.createdAt }.map { session ->
                    val analysis = analyses.get(session.id)?.analysis
                    IndexChunk(
                        id = session.id,
                        at = session.meta.createdAt,
                        durationMs = session.meta.durationMs,
                        summary = analysis?.summary.orEmpty(),
                        tasks = analysis?.tasks?.size ?: 0,
                        people = analysis?.facts?.mapNotNull { it.who }?.distinct().orEmpty(),
                    )
                },
            )
        }
        val index = Index(
            generatedAt = System.currentTimeMillis(),
            folder = FOLDER,
            memory = "$FOLDER/memory.md",
            days = days,
        )
        return json.encodeToString(Index.serializer(), index)
    }

    private fun write(context: Context, relativeDir: String, name: String, mime: String, content: String) {
        val uri = findOrCreate(context, relativeDir, name, mime) ?: return
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray()) }
    }

    private fun append(context: Context, relativeDir: String, name: String, mime: String, content: String) {
        val uri = findOrCreate(context, relativeDir, name, mime) ?: return
        context.contentResolver.openOutputStream(uri, "wa")?.use { it.write(content.toByteArray()) }
    }

    private fun findOrCreate(context: Context, relativeDir: String, name: String, mime: String): Uri? {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val existing = resolver.query(collection, projection, selection, arrayOf(name, relativeDir), null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)) else null
            }
        if (existing != null) return existing
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
        }
        return resolver.insert(collection, values)
    }

    private fun startOfDay(epochMs: Long): Long = Calendar.getInstance().apply {
        timeInMillis = epochMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dateKey(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))

    private fun clock(epochMs: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))

    private fun dayTitle(epochMs: Long): String =
        SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(epochMs))

    private fun span(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes >= 60) "${minutes / 60} ч ${minutes % 60} мин" else "$minutes мин"
    }

    @Serializable
    private data class Index(
        val generatedAt: Long,
        val folder: String,
        val memory: String,
        val days: List<IndexDay>,
    )

    @Serializable
    private data class IndexDay(
        val date: String,
        val file: String,
        val transcript: String,
        val totalMs: Long,
        val chunks: List<IndexChunk>,
    )

    @Serializable
    private data class IndexChunk(
        val id: String,
        val at: Long,
        val durationMs: Long,
        val summary: String,
        val tasks: Int,
        val people: List<String>,
    )
}
