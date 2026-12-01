package dev.mtib.localtranscribe.core.agent

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.ApiKeyStore
import dev.mtib.localtranscribe.core.analysis.DeepSeekClient
import dev.mtib.localtranscribe.core.memory.MemoryStore
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.tasks.TaskStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Calendar

@Serializable
data class AgentTaskDraft(
    val text: String = "",
    val due: String? = null,
    val dueAt: String? = null,
)

/** What the model returns for one spoken turn: the answer, what to remember, what to do. */
@Serializable
data class AgentReply(
    val say: String = "",
    val remember: List<String> = emptyList(),
    val task: AgentTaskDraft? = null,
    val search: String? = null,
    val improvement: String? = null,
    val complete: Int? = null,
)

/**
 * The conversation brain: DeepSeek with the user's memory, open tasks, today's numbers and the last
 * few turns in the prompt, answering in a small JSON protocol so the app can act on it.
 */
object AgentBrain {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun respond(context: Context, command: String, history: List<String>): AgentReply {
        val storedKey = ApiKeyStore.load(context)
        if (storedKey.isNullOrBlank() && ApiKeyStore.isDefaultServer(context)) {
            throw DeepSeekClient.Failure("Нужен ключ DeepSeek — он вводится в настройках", retryable = false)
        }
        val apiKey = storedKey.orEmpty()
        val model = ApiKeyStore.model(context)
        val memory = MemoryStore(context).recentForPrompt(limit = 30)
        val tasks = TaskStore(context).openTexts(limit = 20)
        val today = todayLine(context)
        val user = buildString {
            if (memory.isNotEmpty()) {
                appendLine("Что известно о пользователе:")
                memory.forEach { appendLine("- $it") }
                appendLine()
            }
            if (tasks.isNotEmpty()) {
                appendLine("Открытые задачи:")
                tasks.forEach { appendLine("- $it") }
                appendLine()
            }
            if (today.isNotBlank()) {
                appendLine("Сегодня: $today")
                appendLine()
            }
            if (history.isNotEmpty()) {
                appendLine("Последние реплики:")
                history.takeLast(8).forEach { appendLine(it) }
                appendLine()
            }
            appendLine("Реплика пользователя: $command")
        }
        val raw = DeepSeekClient.chat(apiKey, model, SYSTEM, user, asJson = true, endpoint = ApiKeyStore.endpoint(context))
        return runCatching { json.decodeFromString(AgentReply.serializer(), stripFences(raw)) }
            .getOrElse { AgentReply(say = raw.take(600)) }
    }

    /** Morning briefing text: yesterday in one breath, then what's due today. */
    fun briefing(context: Context, data: String): String {
        val storedKey = ApiKeyStore.load(context)
        if (storedKey.isNullOrBlank() && ApiKeyStore.isDefaultServer(context)) return data
        val apiKey = storedKey.orEmpty()
        val model = ApiKeyStore.model(context)
        val prompt = "Данные за вчера и на сегодня:\n$data\n\n" +
            "Составь утренний брифинг: 3–5 коротких фраз, как говорит личный ассистент. " +
            "Сначала главное из вчерашнего, потом что важно не забыть сегодня. Без списков и markdown."
        return runCatching { DeepSeekClient.chat(apiKey, model, BRIEFING_SYSTEM, prompt, endpoint = ApiKeyStore.endpoint(context)) }.getOrDefault(data)
    }

    private fun todayLine(context: Context): String {
        val sessions = RecordingRepository(context).list()
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = sessions.filter { it.meta.createdAt >= start }
        if (today.isEmpty()) return "записей пока нет"
        val minutes = today.sumOf { it.meta.durationMs } / 60_000
        val latest = today.maxByOrNull { it.meta.createdAt }?.let { session ->
            val analysis = dev.mtib.localtranscribe.core.analysis.AnalysisStore(context).get(session.id)?.analysis
            analysis?.summary?.takeIf { it.isNotBlank() }
        }
        return buildString {
            append("$minutes мин записи, ${today.size} фрагментов")
            if (latest != null) append("; последнее: $latest")
        }
    }

    private fun stripFences(content: String): String {
        val text = content.trim()
        if (!text.startsWith("```")) return text
        return text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    }

    private const val BRIEFING_SYSTEM =
        "Ты — Джарвис, личный ассистент. Говоришь коротко, по-русски, голосом: без списков, " +
            "без markdown, без ссылок. Не выдумывай фактов, которых нет в данных."

    private const val SYSTEM =
        "Ты — Джарвис, личный ассистент внутри приложения, которое весь день слушает микрофон " +
            "телефона и записывает разговоры. Пользователь говорит с тобой голосом, твой ответ " +
            "читает вслух синтезатор, поэтому пиши так, как говорят: без списков, без markdown, " +
            "без ссылок. Представляйся Джарвисом, если спрашивают, кто ты.\n\n" +
            "Верни строго JSON-объект:\n" +
            "{\"say\": \"ответ вслух, 1–3 предложения\", \"remember\": [\"устойчивый факт о пользователе\"], " +
            "\"task\": {\"text\": \"что сделать\", \"due\": \"срок словами или null\", " +
            "\"dueAt\": \"2026-12-02T10:00 или null\"} | null, " +
            "\"search\": \"поисковый запрос по записям\" | null, " +
            "\"improvement\": \"доработка приложения или null\", \"complete\": 3 | null}\n\n" +
            "Правила:\n" +
            "- say — только то, что нужно произнести вслух; если не знаешь, честно скажи;\n" +
            "- remember — только устойчивые сведения о пользователе и его окружении, не задачи и не события;\n" +
            "- task — заполняй, если пользователь просит поставить задачу или напомнить; dueAt — ISO 8601 " +
            "по местному времени, если срок понятен, иначе null; иначе сам task = null;\n" +
            "- search — заполняй, если для ответа нужно найти что-то в записях разговоров (например " +
            "\"что я обещал Ане\"); иначе null;\n" +
            "- improvement — если пользователь просит изменить само приложение (интерфейс, поведение, " +
            "новая функция, исправление), запиши сюда точную задачу одной фразой; иначе null;\n" +
            "- complete — если пользователь говорит, что доработка с таким номером уже сделана, " +
            "поставь её номер; иначе null;\n" +
            "- не выдумывай фактов, которых нет в данных."
}
