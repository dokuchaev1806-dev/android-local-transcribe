package dev.mtib.localtranscribe.core.agent

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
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
 * One greeting a day: when the app is first opened after midnight, Jarvis says what yesterday added
 * up to and what is due today. Local data only, plus one DeepSeek call to make it sound human.
 */
object Briefing {
    private const val PREFS = "agent"
    private const val KEY_LAST = "last_briefing"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Runs on a background thread; safe to call on every app start. */
    fun maybeRun(context: Context) {
        val app = context.applicationContext
        scope.launch { run(app) }
    }

    private fun run(app: Context) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = dayKey(System.currentTimeMillis())
        if (prefs.getString(KEY_LAST, null) == today) return

        val data = buildData(app) ?: return
        val text = runCatching { AgentBrain.briefing(app, data) }.getOrDefault(data)
        if (text.isBlank()) return
        prefs.edit().putString(KEY_LAST, today).apply()
        AgentEngine.pushAssistant(app, text)
    }

    private fun buildData(context: Context): String? {
        val sessions = RecordingRepository(context).list()
        if (sessions.isEmpty()) return null
        val analyses = AnalysisStore(context)
        val todayStart = startOfDay(System.currentTimeMillis())
        val yesterdayStart = startOfDay(todayStart - 1)

        val yesterday = sessions.filter { it.meta.createdAt >= yesterdayStart && it.meta.createdAt < todayStart }
        val yesterdayMinutes = yesterday.sumOf { it.meta.durationMs } / 60_000
        val important = yesterday
            .sortedByDescending { it.meta.createdAt }
            .mapNotNull { analyses.get(it.id)?.analysis }
            .flatMap { it.important }
            .distinct()
            .take(5)
        val summaries = yesterday
            .sortedByDescending { it.meta.createdAt }
            .mapNotNull { analyses.get(it.id)?.analysis?.summary?.takeIf { s -> s.isNotBlank() } }
            .take(3)

        val tasks = TaskStore(context).all().filter { !it.done }.sortedBy { it.dueAt ?: Long.MAX_VALUE }
        val now = System.currentTimeMillis()
        val dayEnd = now + 24 * 60 * 60 * 1000
        val dueToday = tasks.filter { task -> task.dueAt?.let { at -> at in now..dayEnd } == true }
        val overdue = tasks.filter { task -> task.dueAt?.let { at -> at < now } == true }
        val nextTask = tasks.firstOrNull()

        return buildString {
            appendLine("Вчера записано: $yesterdayMinutes минут, фрагментов: ${yesterday.size}.")
            if (summaries.isNotEmpty()) {
                appendLine("О чём говорили вчера:")
                summaries.forEach { appendLine("- $it") }
            }
            if (important.isNotEmpty()) {
                appendLine("Важное из вчерашнего:")
                important.forEach { appendLine("- $it") }
            }
            appendLine("Открытых задач: ${tasks.size}, просрочено: ${overdue.size}, на сегодня: ${dueToday.size}.")
            if (nextTask != null) appendLine("Ближайшая задача: ${nextTask.text}.")
            if (dueToday.isNotEmpty()) {
                appendLine("Задачи на сегодня:")
                dueToday.take(4).forEach { appendLine("- ${it.text}") }
            }
        }.trim()
    }

    private fun startOfDay(epochMs: Long): Long = Calendar.getInstance().apply {
        timeInMillis = epochMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dayKey(epochMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))
}
