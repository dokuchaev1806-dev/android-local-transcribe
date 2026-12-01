package dev.mtib.localtranscribe.core.agent

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.analysis.ApiKeyStore
import dev.mtib.localtranscribe.core.analysis.DeepSeekClient
import dev.mtib.localtranscribe.core.export.DownloadPublisher
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.tasks.TaskStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Sunday-evening review of the week: what was said, who came up, what got done and what is stuck.
 * Generated once a week on the first app start after the week ends, written to
 * Download/Запись/обзоры and posted into the Jarvis conversation.
 */
object WeeklyReview {
    private const val PREFS = "agent"
    private const val KEY_LAST = "last_weekly_review"
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun maybeRun(context: Context) {
        val app = context.applicationContext
        scope.launch { run(app) }
    }

    fun runNow(context: Context) {
        val app = context.applicationContext
        scope.launch { run(app, force = true) }
    }

    private fun run(context: Context, force: Boolean = false) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST, 0L)
        if (!force && now - last < 6 * DAY_MS) return

        val repository = RecordingRepository(context)
        val sessions = repository.list().filter { it.meta.createdAt >= now - 7 * DAY_MS }
        if (sessions.isEmpty()) return
        val analyses = AnalysisStore(context)
        val tasks = TaskStore(context).all()

        val topics = mutableMapOf<String, Int>()
        val people = mutableMapOf<String, Int>()
        var minutes = 0L
        for (session in sessions) {
            minutes += session.meta.durationMs / 60_000
            val analysis = analyses.get(session.id)?.analysis ?: continue
            analysis.topics.forEach { topics[it] = (topics[it] ?: 0) + 1 }
            analysis.facts.mapNotNull { it.who }.forEach { people[it] = (people[it] ?: 0) + 1 }
        }
        val doneTasks = tasks.filter { it.done }.size
        val openTasks = tasks.filter { !it.done }.size
        val data = buildString {
            appendLine("За неделю: $minutes минут записи, ${sessions.size} фрагментов.")
            if (topics.isNotEmpty()) {
                appendLine("Темы: " + topics.entries.sortedByDescending { it.value }.take(8)
                    .joinToString(", ") { "${it.key} (${it.value})" })
            }
            if (people.isNotEmpty()) {
                appendLine("Люди: " + people.entries.sortedByDescending { it.value }.take(8)
                    .joinToString(", ") { "${it.key} (${it.value})" })
            }
            appendLine("Задачи: открыто $openTasks, закрыто $doneTasks.")
            val open = tasks.filter { !it.done }.take(6).joinToString("; ") { it.text }
            if (open.isNotEmpty()) appendLine("Что висит: $open")
        }.trim()

        val text = runCatching { compose(context, data) }.getOrDefault(data)
        if (text.isBlank()) return

        val file = "обзоры/${weekKey(now)}.md"
        DownloadPublisher.write(
            context,
            file.substringAfterLast('/'),
            "text/markdown",
            "# Неделя ${weekKey(now)}\n\n$text\n",
            folder = DownloadPublisher.FOLDER + "/обзоры/",
        )
        prefs.edit().putLong(KEY_LAST, now).apply()
        AgentEngine.pushAssistant(context, text)
    }

    private fun compose(context: Context, data: String): String {
        val key = ApiKeyStore.load(context)
        if (key.isNullOrBlank() && ApiKeyStore.isDefaultServer(context)) return data
        val model = ApiKeyStore.model(context)
        val prompt = "Данные за неделю:\n$data\n\n" +
            "Напиши недельный обзор: 6–8 коротких фраз. Что было главным, что повторялось, " +
            "кто появлялся чаще других, что сделано и что зависло. Без списков и markdown."
        return DeepSeekClient.chat(
            apiKey = key.orEmpty(),
            model = model,
            system = "Ты — Джарвис. Говоришь коротко, по-русски, без списков и markdown.",
            user = prompt,
            endpoint = ApiKeyStore.endpoint(context),
        )
    }

    private fun weekKey(epochMs: Long): String {
        val calendar = Calendar.getInstance().apply { timeInMillis = epochMs }
        return "${calendar.get(Calendar.YEAR)}-W" +
            String.format(Locale.US, "%02d", calendar.get(Calendar.WEEK_OF_YEAR))
    }
}
