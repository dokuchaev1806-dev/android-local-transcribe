package dev.mtib.localtranscribe.core.analysis

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import dev.mtib.localtranscribe.core.Diag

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
        val analysis = parseAnalysis(content)
            ?: analyzeCompact(apiKey, model, text, endpoint)
            ?: throw Failure("DeepSeek вернул не JSON разбора", retryable = true)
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
    data class MergeItem(
        val index: Int,
        val parakeet: String,
        val vosk: String,
        val whisper: String = "",
    )

    /**
     * Two recognisers rarely agree word for word. For the phrases where they differ, the model picks
     * the reading that is Russian and makes sense, which is cheaper and safer than asking it to
     * rewrite everything. Returns the final text for the phrases it could settle.
     */
    fun mergeLines(
        apiKey: String,
        model: String,
        items: List<MergeItem>,
        endpoint: String,
    ): Map<Int, String> {
        val out = mutableMapOf<Int, String>()
        for (batch in items.chunked(MERGE_BATCH)) {
            val payload = buildString {
                for (item in batch) {
                    appendLine("${item.index}| parakeet: ${item.parakeet}")
                    appendLine("${item.index}| vosk: ${item.vosk}")
                    if (item.whisper.isNotBlank()) appendLine("${item.index}| whisper: ${item.whisper}")
                }
            }
            val request = ChatRequest(
                model = model,
                messages = listOf(
                    Message(role = "system", content = MERGE_PROMPT),
                    Message(role = "user", content = payload),
                ),
                temperature = 0.1,
                response_format = ResponseFormat(type = "json_object"),
                max_tokens = 4000,
            )
            val raw = runCatching { post(apiKey, json.encodeToString(ChatRequest.serializer(), request), endpoint) }
                .getOrNull() ?: continue
            val content = runCatching {
                json.decodeFromString(ChatResponse.serializer(), raw).choices.firstOrNull()?.message?.content
            }.getOrNull() ?: continue
            val lines = parseLines(content) ?: continue
            batch.forEachIndexed { position, item ->
                lines.getOrNull(position)?.trim()?.takeIf { it.isNotEmpty() }?.let { out[item.index] = it }
            }
        }
        return out
    }

    private fun parseLines(content: String): List<String>? {
        val text = stripFences(content)
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            json.decodeFromString(LinesResponse.serializer(), text.substring(start, end + 1))
        }.getOrNull()?.lines
    }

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

    /**
     * The model sometimes wraps JSON in prose or gets cut off by the token limit. Take the object
     * between the first "{" and the last "}", and when even that is broken, close the open brackets.
     */
    private fun parseAnalysis(content: String): Analysis? {
        val text = stripFences(content)
        val start = text.indexOf('{')
        if (start < 0) return null
        val end = text.lastIndexOf('}')
        val candidates = buildList {
            if (end > start) add(text.substring(start, end + 1))
            add(text.substring(start))
            add(balanceJson(text.substring(start)))
        }
        for (candidate in candidates) {
            runCatching { json.decodeFromString(Analysis.serializer(), candidate) }.getOrNull()?.let { return it }
        }
        return null
    }

    /** Drops the half-written tail and closes whatever brackets are still open. */
    private fun balanceJson(text: String): String {
        val out = StringBuilder()
        var depth = 0
        var inString = false
        var escaped = false
        var lastSafe = 0
        for (ch in text) {
            if (inString) {
                out.append(ch)
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> { inString = true; out.append(ch) }
                '{', '[' -> { depth++; out.append(ch) }
                '}', ']' -> {
                    depth--
                    out.append(ch)
                    if (depth == 0) lastSafe = out.length
                }
                ',' -> out.append(ch)
                else -> out.append(ch)
            }
            if (depth == 1 && ch == ',') lastSafe = out.length - 1
        }
        val head = if (lastSafe > 0) out.substring(0, lastSafe) else out.toString()
        val trimmed = head.trimEnd().trimEnd(',')
        val open = StringBuilder()
        var d = 0
        var str = false
        var esc = false
        for (ch in trimmed) {
            if (str) {
                when {
                    esc -> esc = false
                    ch == '\\' -> esc = true
                    ch == '"' -> str = false
                }
                continue
            }
            when (ch) {
                '"' -> str = true
                '{', '[' -> d++
                '}', ']' -> d--
            }
        }
        if (str) open.append('"')
        repeat(d.coerceAtLeast(0)) { open.append('}') }
        return trimmed + open
    }

    /** Last resort: a short summary-only answer always fits, so the recording is never left empty. */
    private fun analyzeCompact(apiKey: String, model: String, transcript: String, endpoint: String): Analysis? =
        runCatching {
            val request = ChatRequest(
                model = model,
                messages = listOf(
                    Message(role = "system", content = COMPACT_PROMPT),
                    Message(role = "user", content = transcript.take(COMPACT_CHARS)),
                ),
                response_format = ResponseFormat(type = "json_object"),
                max_tokens = 1500,
            )
            val raw = post(apiKey, json.encodeToString(ChatRequest.serializer(), request), endpoint)
            val content = json.decodeFromString(ChatResponse.serializer(), raw).choices.firstOrNull()?.message?.content
                ?: return@runCatching null
            parseAnalysis(content)?.also { Diag.log("ai.compact", "model=$model") }
        }.getOrNull()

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

    private const val MERGE_BATCH = 40
    private const val MERGE_PROMPT =
        "Ты редактор расшифровки разговора на русском. На вход идут варианты одной фразы от двух-трёх " +
            "движков: parakeet (может уходить в английский), vosk (только русский, но грубее) и иногда " +
            "whisper (третий, медленный, но независимый). Для каждого набора строк " +
            "верни один итоговый текст по-русски: выбери более верный вариант, поправь очевидные ошибки " +
            "распознавания, расставь знаки препинания. Ничего не добавляй от себя; если все варианты " +
            "бессмысленны — пустая строка. Ответ — строго JSON {\"lines\": [\"…\", \"…\"]}, " +
            "строк ровно столько же, сколько пар, в том же порядке."

    private const val COMPACT_CHARS = 20_000
    private const val COMPACT_PROMPT =
        "Сожми транскрипт разговора. Ответ — только JSON без пояснений: " +
            "{\"summary\":\"2-4 предложения по-русски\",\"important\":[\"до 5 пунктов\"],\"topics\":[\"до 5 тем\"]}"

    private const val SYSTEM_PROMPT =
        "Ты разбираешь расшифровку разговора на русском языке. Отвечай строго одним JSON-объектом " +
            "без пояснений и без markdown. Фразы могут начинаться с подписи говорящего «Голос N:» — " +
            "учитывай, кто что сказал: задачи и обещания приписывай тому, кто их произнёс, а в поле " +
            "who указывай имя, если из разговора понятно, кого так называют; иначе оставляй «Голос N»."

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
        val max_tokens: Int = 8000,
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

@Serializable
private data class LinesResponse(val lines: List<String> = emptyList())
