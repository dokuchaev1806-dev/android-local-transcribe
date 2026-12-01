package dev.mtib.localtranscribe.core.notion

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.Analysis
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.memory.MemoryStore
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.session.RecordingSession
import dev.mtib.localtranscribe.core.tasks.TaskStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Pushes what the app knows into Notion: one page per day under the chosen parent page, plus one
 * memory page. Incremental by design — every page remembers the newest chunk and fact it already
 * has, so a repeat push appends only what is new. Task checkboxes are remembered by block id, so a
 * task finished later (by voice or by tapping) is ticked in Notion instead of being duplicated.
 */
object NotionSync {
    private const val STATE_FILE = "notion.json"
    private const val MAX_DAYS = 14

    @Serializable
    private data class DayState(val pageId: String = "", val lastAt: Long = 0L)

    @Serializable
    private data class State(
        val days: Map<String, DayState> = emptyMap(),
        val memoryPageId: String = "",
        val memoryAt: Long = 0L,
        val taskBlocks: Map<String, String> = emptyMap(),
        val doneMarked: List<String> = emptyList(),
    )

    sealed interface Result {
        data object NotConfigured : Result
        data class Pushed(val pages: Int, val blocks: Int) : Result
        data class Failed(val message: String) : Result
    }

    private val _state = MutableStateFlow<Result>(Result.NotConfigured)
    val state: StateFlow<Result> = _state.asStateFlow()

    @Synchronized
    fun push(context: Context): Result {
        val app = context.applicationContext
        val token = NotionKeyStore.token(app)
        val parent = NotionKeyStore.parentPage(app)
        if (token.isNullOrBlank() || parent.isBlank()) {
            _state.value = Result.NotConfigured
            return Result.NotConfigured
        }
        val result = try {
            pushInternal(app, token, parent)
        } catch (e: NotionClient.Failure) {
            Result.Failed(e.message ?: "Ошибка Notion")
        } catch (e: Exception) {
            Result.Failed(e.message ?: "Ошибка Notion")
        }
        _state.value = result
        return result
    }

    /** Ticks a task's checkbox in Notion when it was marked done in the app. Best effort. */
    fun markDone(context: Context, taskKey: String) {
        val app = context.applicationContext
        val token = NotionKeyStore.token(app) ?: return
        val state = load(app)
        val blockId = state.taskBlocks[taskKey] ?: return
        if (taskKey in state.doneMarked) return
        runCatching {
            NotionClient.setTodoChecked(token, blockId, true)
            save(app, state.copy(doneMarked = state.doneMarked + taskKey))
        }
    }

    private fun pushInternal(app: Context, token: String, parent: String): Result {
        val repository = RecordingRepository(app)
        val analyses = AnalysisStore(app)
        val memory = MemoryStore(app)
        val taskStore = TaskStore(app)
        var state = load(app)
        var pages = 0
        var blocks = 0

        val days = repository.list()
            .filter { it.transcript.isNotBlank() }
            .groupBy { dateKey(it.meta.createdAt) }
            .entries
            .sortedByDescending { it.key }
            .take(MAX_DAYS)

        for ((date, sessions) in days) {
            val known = state.days[date]
            val fresh = sessions
                .filter { it.meta.createdAt > (known?.lastAt ?: 0L) }
                .sortedBy { it.meta.createdAt }
            if (fresh.isEmpty()) continue
            val planned = mutableListOf<Planned>()
            val doneMap = taskStore.doneMap()
            for (session in fresh) {
                planned += dayBlocks(session, analyses.get(session.id)?.analysis, taskStore, doneMap)
            }
            if (planned.isEmpty()) continue
            val plannedBlocks = planned.map { it.block }
            val pageId: String
            val ids: List<String>
            if (known == null || known.pageId.isBlank()) {
                val created = NotionClient.createPage(token, parent, "Запись · ${dayTitle(date)}", plannedBlocks)
                pageId = created.pageId
                ids = created.blockIds
                pages++
            } else {
                pageId = known.pageId
                ids = NotionClient.appendBlocks(token, pageId, plannedBlocks)
            }
            blocks += planned.size
            state = state.copy(
                days = state.days + (date to DayState(pageId = pageId, lastAt = fresh.maxOf { it.meta.createdAt })),
            )
            state = rememberTaskBlocks(state, planned, ids)
            save(app, state)
        }

        val facts = memory.entries().filter { it.firstSeen > state.memoryAt }.sortedBy { it.firstSeen }
        if (facts.isNotEmpty()) {
            val factBlocks = facts.map { entry ->
                NotionClient.bullet(entry.text + if (entry.mentions > 1) " · упоминалось ${entry.mentions} раз" else "")
            }
            val pageId = if (state.memoryPageId.isBlank()) {
                pages++
                NotionClient.createPage(token, parent, "Память · Запись", factBlocks).pageId
            } else {
                NotionClient.appendBlocks(token, state.memoryPageId, factBlocks)
                state.memoryPageId
            }
            blocks += factBlocks.size
            state = state.copy(memoryPageId = pageId, memoryAt = facts.maxOf { it.firstSeen })
            save(app, state)
        }

        state = reconcileDone(token, app, state)
        return Result.Pushed(pages = pages, blocks = blocks)
    }

    private fun reconcileDone(token: String, app: Context, state: State): State {
        var current = state
        val done = TaskStore(app).all().filter { it.done }.map { it.key }
        for (key in done) {
            val blockId = current.taskBlocks[key] ?: continue
            if (key in current.doneMarked) continue
            runCatching {
                NotionClient.setTodoChecked(token, blockId, true)
                current = current.copy(doneMarked = current.doneMarked + key)
            }
        }
        if (current !== state) save(app, current)
        return current
    }

    private fun rememberTaskBlocks(state: State, planned: List<Planned>, ids: List<String>): State {
        var map = state.taskBlocks
        planned.forEachIndexed { index, item ->
            val key = item.taskKey ?: return@forEachIndexed
            val id = ids.getOrNull(index) ?: return@forEachIndexed
            map = map + (key to id)
        }
        return state.copy(taskBlocks = map)
    }

    private data class Planned(val block: JsonObject, val taskKey: String?)

    private fun dayBlocks(
        session: RecordingSession,
        analysis: Analysis?,
        taskStore: TaskStore,
        doneMap: Map<String, Boolean>,
    ): List<Planned> {
        val out = mutableListOf<Planned>()
        out += Planned(NotionClient.heading2("${clock(session.meta.createdAt)} — ${span(session.meta.durationMs)}"), null)
        if (analysis == null) {
            out += Planned(NotionClient.paragraph("Разбор ещё не готов."), null)
            return out
        }
        if (analysis.summary.isNotBlank()) {
            out += Planned(NotionClient.paragraph(analysis.summary), null)
        }
        if (analysis.important.isNotEmpty()) {
            out += Planned(NotionClient.paragraph("Важное"), null)
            analysis.important.forEach { out += Planned(NotionClient.bullet(it), null) }
        }
        if (analysis.events.isNotEmpty()) {
            out += Planned(NotionClient.paragraph("События"), null)
            analysis.events.forEach { out += Planned(NotionClient.bullet(it), null) }
        }
        if (analysis.tasks.isNotEmpty()) {
            analysis.tasks.forEach { task ->
                val key = taskStore.keyOf(task.text)
                val checked = doneMap[key] == true
                val due = task.due?.takeIf { it.isNotBlank() }
                val text = if (due != null) "${task.text} — $due" else task.text
                out += Planned(NotionClient.todo(text, checked), key)
            }
        }
        if (analysis.topics.isNotEmpty()) {
            out += Planned(NotionClient.paragraph("Темы: " + analysis.topics.joinToString(", ")), null)
        }
        val people = analysis.facts.mapNotNull { it.who }.filter { it.isNotBlank() }.distinct()
        if (people.isNotEmpty()) {
            out += Planned(NotionClient.paragraph("Люди: " + people.joinToString(", ")), null)
        }
        return out
    }

    private fun load(context: Context): State {
        val file = File(context.filesDir, STATE_FILE)
        if (!file.exists()) return State()
        return runCatching {
            Json { ignoreUnknownKeys = true }.decodeFromString(State.serializer(), file.readText())
        }.getOrDefault(State())
    }

    private fun save(context: Context, state: State) {
        File(context.filesDir, STATE_FILE).writeText(
            Json { prettyPrint = true; encodeDefaults = true }.encodeToString(State.serializer(), state),
        )
    }

    private fun dateKey(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(startOfDay(epochMs)))

    private fun startOfDay(epochMs: Long): Long = Calendar.getInstance().apply {
        timeInMillis = epochMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dayTitle(dateKey: String): String = runCatching {
        val parsed = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateKey)!!
        SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(parsed)
    }.getOrDefault(dateKey)

    private fun clock(epochMs: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(epochMs))

    private fun span(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes >= 60) "${minutes / 60} ч ${minutes % 60} мин" else "$minutes мин"
    }
}
