package dev.mtib.localtranscribe.core.analysis

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns one recording's transcript into structured notes with DeepSeek's chat completions API.
 * This is the only place in the app that touches the network, and it only ever sends text.
 */
object DeepSeekClient {

    private const val MAX_TRANSCRIPT_CHARS = 48_000

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        explicitNulls = false
    }

    /** A failed request: [retryable] is false for auth/quota problems where retrying won't help. */
    class Failure(message: String, val retryable: Boolean) : Exception(message)

    fun analyze(
        apiKey: String,
        model: String,
        transcript: String,
        known: List<String> = emptyList(),
        openTasks: List<String> = emptyList(),
        recordedAt: Long = System.currentTimeMillis(),
        endpoint: String,
    ): Analysis {
        val text = transcript.trim()
        if (text.isBlank()) return Analysis(model = model, analyzedAt = System.currentTimeMillis())

        val request = ChatRequest(
            model = model,
            messages = listOf(
                Message(role = "system", content = SYSTEM_PROMPT),
                Message(role = "user", content = userPrompt(text.take(MAX_TRANSCRIPT_CHARS), known, openTasks, recordedAt)),
            ),
            response_format = ResponseFormat(type = "json_object"),
        )
        val raw = post(apiKey, json.encodeToString(ChatRequest.serializer(), request), endpoint)
        val parsed = runCatching { json.decodeFromString(ChatResponse.serializer(), raw) }
            .getOrElse { throw Failure("Не удалось прочитать ответ DeepSeek", retryable = true) }
        val content = parsed.choices.firstOrNull()?.message?.content
            ?: throw Failure("DeepSeek вернул пустой ответ", retryable = true)
        val analysis = runCatching { json.decodeFromString(Analysis.serializer(), stripFences(content)) }
            .getOrElse { throw Failure("DeepSeek вернул не JSON разбора", retryable = true) }
        return analysis.copy(model = model, analyzedAt = System.currentTimeMillis())
    }

    /** Free-form chat completion: the assistant's text back, no parsing of our own. */
    fun chat(
        apiKey: String,
        model: String,
        system: String,
        user: String,
        asJson: Boolean = false,
        endpoint: String,
    ): String {
        val request = ChatRequest(
            model = model,
            messages = listOf(Message(role = "system", content = system), Message(role = "user", content = user)),
            temperature = if (asJson) 0.2 else 0.6,
            response_format = if (asJson) ResponseFormat(type = "json_object") else null,
        )
        val raw = post(apiKey, json.encodeToString(ChatRequest.serializer(), request), endpoint)
        val parsed = runCatching { json.decodeFromString(ChatResponse.serializer(), raw) }
            .getOrElse { throw Failure("Не удалось прочитать ответ DeepSeek", retryable = true) }
        return parsed.choices.firstOrNull()?.message?.content?.trim()?.takeIf { it.isNotBlank() }
            ?: throw Failure("DeepSeek вернул пустой ответ", retryable = true)
    }

    /** Answers a question over the given transcript fragments, citing them as [1], [2], … */
    fun ask(apiKey: String, model: String, question: String, fragments: List<String>, endpoint: String): String {
        val request = ChatRequest(
            model = model,
            messages = listOf(
                Message(role = "system", content = ASK_SYSTEM),
                Message(role = "user", content = askPrompt(question, fragments)),
            ),
        )
        val raw = post(apiKey, json.encodeToString(ChatRequest.serializer(), request), endpoint)
        val parsed = runCatching { json.decodeFromString(ChatResponse.serializer(), raw) }
            .getOrElse { throw Failure("Не удалось прочитать ответ DeepSeek", retryable = true) }
        return parsed.choices.firstOrNull()?.message?.content?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: throw Failure("DeepSeek вернул пустой ответ", retryable = true)
    }

    private fun askPrompt(question: String, fragments: List<String>): String {
        val builder = StringBuilder("Вопрос: $question\n\nФрагменты расшифровок:\n")
        var used = 0
        fragments.forEachIndexed { index, text ->
            if (used >= ASK_BUDGET_CHARS) return@forEachIndexed
            val piece = text.take(ASK_BUDGET_CHARS - used)
            builder.append("\n[").append(index + 1).append("] ").append(piece).append('\n')
            used += piece.length
        }
        return builder.toString()
    }

    private fun post(apiKey: String, body: String, endpoint: String): String {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 120_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw Failure(messageFor(code, response), retryable = code == 429 || code >= 500)
            return response
        } catch (e: IOException) {
            throw Failure("Нет связи с DeepSeek: ${e.message ?: "сеть недоступна"}", retryable = true)
        } finally {
            connection.disconnect()
        }
    }

    private fun messageFor(code: Int, body: String): String = when (code) {
        401 -> "DeepSeek не принял ключ (401)"
        402 -> "На счёте DeepSeek закончились средства (402)"
        429 -> "Слишком много запросов к DeepSeek (429)"
        else -> "DeepSeek ответил $code: " + body.take(200)
    }

    private fun stripFences(content: String): String {
        val text = content.trim()
        if (!text.startsWith("```")) return text
        return text.removePrefix("```json").removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun userPrompt(
        transcript: String,
        known: List<String>,
        openTasks: List<String>,
        recordedAt: Long,
    ): String {
        val clock = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale.getDefault()).format(Date(recordedAt))
        val rules = """
            Разбери расшифровку разговора и верни один JSON-объект:
            {"summary": "...", "important": ["..."], "events": ["..."], "tasks": [{"text": "...", "due": "словами или null", "dueAt": "2026-12-02T10:00 или null"}], "completed": ["..."], "facts": [{"text": "...", "who": "имя или null"}], "topics": ["..."]}

            Запись сделана: $clock.

            Правила:
            - summary — 1–3 предложения о сути разговора;
            - important — то, что стоит запомнить: факты, договорённости, цифры, имена;
            - events — события и встречи, если в тексте названы дата или время;
            - tasks — поручения и обещания; due — срок словами, как его назвали; dueAt — тот же срок
              в формате ISO 8601 по местному времени (например 2026-12-02T10:00), если из текста и
              времени записи понятно, когда это делать. Не додумывай: сомневаешься — null;
            - completed — задачи из списка ниже, которые в этом разговоре закрыли: «сделал»,
              «отправил», «готово», «уже не надо». Пиши текст так, чтобы его можно было сопоставить
              со списком; если непонятно, что именно закрыли — оставь пустым;
            - facts — устойчивые сведения, которые пригодятся в будущем: кто есть кто, что человек
              любит или не любит, постоянные договорённости, номера, адреса. who — имя человека,
              о котором факт, или null. Не повторяй задачи и события в facts;
            - topics — 2–5 коротких тем;
            - чего нет в тексте — оставь пустым, не выдумывай.
        """.trimIndent()
        val knownBlock = if (known.isEmpty()) {
            ""
        } else {
            "\n\nЧто уже известно из прошлых разговоров (не повторяй это в facts):\n" +
                known.joinToString("\n") { "- $it" }
        }
        val tasksBlock = if (openTasks.isEmpty()) {
            ""
        } else {
            "\n\nНезакрытые задачи из прошлых разговоров (если видно, что какая-то выполнена, " +
                "перечисли её в completed):\n" + openTasks.joinToString("\n") { "- $it" }
        }
        return rules + knownBlock + tasksBlock + "\n\nРасшифровка:\n" + transcript
    }

    private const val SYSTEM_PROMPT =
        "Ты разбираешь расшифровку разговора на русском языке. Отвечай строго одним JSON-объектом " +
            "без пояснений и без markdown."

    private const val ASK_SYSTEM =
        "Ты отвечаешь на вопросы по расшифровкам разговоров. Отвечай по-русски, коротко и по делу. " +
            "Ссылайся на фрагменты номерами в квадратных скобках, например [1]. " +
            "Если ответа в тексте нет — прямо скажи, что не нашёл."

    private const val ASK_BUDGET_CHARS = 40_000

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<Message>,
        val temperature: Double = 0.2,
        val response_format: ResponseFormat? = null,
    )

    @Serializable
    private data class Message(val role: String, val content: String)

    @Serializable
    private data class ResponseFormat(val type: String)

    @Serializable
    private data class ChatResponse(val choices: List<Choice> = emptyList())

    @Serializable
    private data class Choice(val message: MessageContent = MessageContent())

    @Serializable
    private data class MessageContent(val content: String? = null)
}
