package dev.mtib.localtranscribe.core.agent

import android.content.Context
import dev.mtib.localtranscribe.core.Diag
import dev.mtib.localtranscribe.core.RecordingController
import dev.mtib.localtranscribe.core.analysis.ApiKeyStore
import dev.mtib.localtranscribe.core.analysis.DeepSeekClient
import dev.mtib.localtranscribe.core.analysis.MemoryFact
import dev.mtib.localtranscribe.core.memory.MemoryStore
import dev.mtib.localtranscribe.core.search.SearchIndex
import dev.mtib.localtranscribe.core.tasks.TaskStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

@Serializable
data class AgentMessage(
    val role: String,
    val text: String,
    val at: Long,
)

/**
 * Jarvis: listens to the transcript the recorder is already producing, wakes on the wake word,
 * answers through DeepSeek, acts on the reply (remember a fact, add a task, search the recordings)
 * and speaks the answer with the system voice.
 *
 * No extra speech model and no extra microphone: the day-mode pipeline is the ears.
 */
object AgentEngine {
    val WAKE_WORDS = listOf(
        "джарвис", "джарвиз", "джарвисс", "джарви",
        "джервис", "джерви", "жарвис", "жарвиз", "жарви",
        "jarvis", "jarvi",
    )
    const val PUBLIC_NAME = "Джарвис"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json { ignoreUnknownKeys = true }
    private var watcher: Job? = null
    private var appContext: Context? = null
    private var speaker: Speaker? = null

    /** What he said last, so his own voice coming back can be told apart from a real question. */
    @Volatile
    private var lastSpoken: String = ""

    private val _messages = MutableStateFlow<List<AgentMessage>>(emptyList())
    val messages: StateFlow<List<AgentMessage>> = _messages.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** Starts the ears and the voice once per process; safe to call on every app start. */
    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
            _messages.value = load(app)
            speaker = Speaker(app)
        }
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            // The ears must survive a thrown error: without this, one bad phrase silenced Jarvis
            // until the app was restarted, which looks exactly like "he doesn't hear me".
            while (isActive) {
                try {
                    watch()
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Diag.log("jarvis.err", error.message ?: "ошибка")
                    kotlinx.coroutines.delay(1_500)
                }
            }
        }
    }

    /** A typed message takes the same path as a spoken one. */
    fun ask(context: Context, text: String) {
        val command = text.trim()
        if (command.length < 2) return
        init(context)
        scope.launch { handle(context.applicationContext, command) }
    }

    fun speak(context: Context, text: String) {
        init(context)
        lastSpoken = text
        speaker?.speak(text)
    }

    /** Puts a message from Jarvis into the conversation and says it aloud (used by the briefing). */
    fun pushAssistant(context: Context, text: String) {
        init(context)
        val message = AgentMessage(role = "assistant", text = text, at = System.currentTimeMillis())
        append(context.applicationContext, message)
        lastSpoken = text
        speaker?.speak(text)
    }

    private suspend fun watch() {
        var cursor = 0
        var pendingAt = -1
        var wasSpeaking = false
        var ignoreUntil = 0L
        var lastSkipLog = 0L
        RecordingController.committed.collect { text ->
            if (text.length < cursor) {
                cursor = 0
                pendingAt = -1
            }
            val speaking = speaker?.speaking == true
            if (wasSpeaking && !speaking) ignoreUntil = System.currentTimeMillis() + ECHO_MS
            wasSpeaking = speaking
            // While he talks, the microphone stays open — that is the only way to be cut off the
            // way a person is. Only his own words are dropped, and only when they are recognised.
            if (speaking) {
                val tail = text.takeLast(80).lowercase()
                if (INTERRUPT.containsMatchIn(tail)) {
                    Diag.log("jarvis.barge", tail.take(40))
                    speaker?.stop()
                    ignoreUntil = 0L
                }
                cursor = text.length
                pendingAt = -1
                return@collect
            }
            if (System.currentTimeMillis() < ignoreUntil && isEcho(text, lastSpoken)) {
                val now = System.currentTimeMillis()
                if (now - lastSkipLog > 30_000) {
                    lastSkipLog = now
                    Diag.log("jarvis.skip", "len=${text.length} echo")
                }
                cursor = text.length
                pendingAt = -1
                return@collect
            }
            val lower = text.lowercase()
            val name = findName(lower, cursor)
            if (name != null) {
                Diag.log("jarvis.asr", text.takeLast(160))
            }
            if (pendingAt >= 0) {
                val rest = text.substring(pendingAt.coerceAtMost(text.length)).trim { it in TRIM }
                if (rest.length < 3) return@collect
                cursor = pendingAt + rest.length
                pendingAt = -1
                appContext?.let { handle(it, rest) }
                return@collect
            }
            val hit = name ?: return@collect
            val after = (hit.last + 1).coerceAtMost(text.length)
            val command = text.substring(after).trim { it in TRIM }
            cursor = after
            if (command.length < 3) {
                pendingAt = after
                return@collect
            }
            cursor = after + command.length
            appContext?.let { handle(it, command) }
        }
    }

    private suspend fun handle(context: Context, command: String) {
        append(context, AgentMessage(role = "user", text = command, at = System.currentTimeMillis()))
        _busy.value = true
        try {
            val history = _messages.value.takeLast(10).map { "${if (it.role == "user") "пользователь" else PUBLIC_NAME}: ${it.text}" }
            val reply = withContext(Dispatchers.IO) { AgentBrain.respond(context, command, history) }

            withContext(Dispatchers.IO) {
                if (reply.remember.isNotEmpty()) {
                    MemoryStore(context).add(reply.remember.map { MemoryFact(text = it.trim()) }, "agent")
                }
                reply.task?.let { draft ->
                    val text = draft.text.trim()
                    if (text.length >= 3) {
                        TaskStore(context).add(text, draft.due, parseIso(draft.dueAt))
                    }
                }
            }

            val backlog = BacklogStore(context)
            val added = reply.improvement?.trim()?.takeIf { it.length >= 4 }?.let { backlog.add(it) }
            val completedId = reply.complete
            val completed = completedId != null && backlog.markDone(completedId)

            var answer = when {
                added != null -> "Записал доработку номер ${added.id}: ${added.text}. Скажешь «изучить» — возьмусь."
                completedId != null && completed -> "Отметил доработку номер $completedId как сделанную."
                completedId != null -> "Не нашёл доработку с номером $completedId."
                else -> reply.say.ifBlank { "Слушаю." }
            }
            val searchFor = reply.search
            if (!searchFor.isNullOrBlank()) {
                val found = withContext(Dispatchers.IO) { SearchIndex(context).search(searchFor, limit = 6) }
                val apiKey = ApiKeyStore.load(context).orEmpty()
                if (found.isNotEmpty() && (apiKey.isNotBlank() || !ApiKeyStore.isDefaultServer(context))) {
                    val fragments = found.map {
                        "${formatStamp(it.session.meta.createdAt)}: ${it.session.transcript.trim()}"
                    }
                    val spoken = runCatching {
                        withContext(Dispatchers.IO) {
                            DeepSeekClient.ask(apiKey, ApiKeyStore.model(context), command, fragments, ApiKeyStore.endpoint(context))
                        }
                    }.getOrNull()
                    if (!spoken.isNullOrBlank()) answer = spoken
                }
            }

            Diag.log("jarvis.reply", answer.take(120))
            append(context, AgentMessage(role = "assistant", text = answer, at = System.currentTimeMillis()))
            lastSpoken = answer
            speaker?.speak(answer)
        } catch (e: Exception) {
            val message = e.message ?: "Не получилось ответить"
            append(context, AgentMessage(role = "assistant", text = message, at = System.currentTimeMillis()))
            speaker?.speak(message)
        } finally {
            _busy.value = false
        }
    }

    private fun append(context: Context, message: AgentMessage) {
        _messages.value = (_messages.value + message).takeLast(MAX_MESSAGES)
        runCatching { save(context, _messages.value) }
    }

    private fun load(context: Context): List<AgentMessage> {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return emptyList()
        return runCatching {
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(AgentMessage.serializer()), file.readText())
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, messages: List<AgentMessage>) {
        File(context.filesDir, FILE).writeText(
            json.encodeToString(kotlinx.serialization.builtins.ListSerializer(AgentMessage.serializer()), messages),
        )
    }

    private fun parseIso(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val normalized = value.trim().replace(' ', 'T')
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(normalized)?.time
        }.getOrNull()
    }

    private fun formatStamp(epochMs: Long): String =
        SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(java.util.Date(epochMs))

    /**
     * Where his name is, if anywhere. The recognisers spell «Джарвис» however the audio suggests —
     * "джазость", "бежарьтесь", "жарьтесь" are real transcripts — so a word that carries the core
     * of the name counts too. A false wake costs a short answer; a name that never answers costs
     * the whole assistant.
     */
    private fun findName(text: String, from: Int): IntRange? {
        WAKE_PATTERN.find(text, from)?.let { return it.range }
        for (match in WORD.findAll(text.substring(from))) {
            val word = match.value.lowercase()
            if (word.length < 5) continue
            val range = (match.range.first + from)..(match.range.last + from)
            val looksLikeName = word.contains("арви") || word.contains("jarvi") ||
                word.startsWith("джарв") || word.startsWith("джерви") || word.startsWith("жарв") ||
                (word.length in 6..9 && levenshtein(word, "джарвис") <= 2)
            if (looksLikeName) return range
        }
        return null
    }

    private fun levenshtein(a: String, b: String): Int {
        val row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var previous = row[0]
            row[0] = i
            for (j in 1..b.length) {
                val keep = row[j]
                row[j] = minOf(row[j] + 1, row[j - 1] + 1, previous + if (a[i - 1] == b[j - 1]) 0 else 1)
                previous = keep
            }
        }
        return row[b.length]
    }

    /** True when what was just heard is his own voice coming back through the microphone. */
    private fun isEcho(heard: String, spoken: String): Boolean {
        if (spoken.isBlank()) return false
        if (INTERRUPT.containsMatchIn(heard.lowercase())) return false
        val all = HEARD_WORD.findAll(heard).map { it.value.lowercase() }.toList()
        if (all.isEmpty()) return true
        val mine = HEARD_WORD.findAll(spoken).map { it.value.lowercase() }.toSet()
        val content = all.filter { it !in STOP_WORDS }
        if (content.size < 2) return all.all { it in mine }
        return content.count { it in mine }.toDouble() / content.size >= 0.6
    }

    private val TRIM = setOf(' ', ',', '.', '!', '?', ':', ';', '—', '-', '…')
    private const val ECHO_MS = 3_000L

    private val WORD = Regex("\\p{L}+")
    private val HEARD_WORD = Regex("\\p{L}+")
    private val WAKE_PATTERN = Regex(
        "(?<!\\p{L})(?:(?:эй|хей|окей|ок|привет)[\\s,]*)?(?:джарвис|джарвиз|джарвисс|джервис|жарвис|жарвиз|jarvis)(?!\\p{L})",
    )
    private val INTERRUPT = Regex(
        "(?<!\\p{L})(стоп|хватит|подожди|погоди|замолчи|тихо|отмена|отмени|не\\s+надо|enough|stop|wait)(?!\\p{L})",
    )
    private val STOP_WORDS = setOf(
        "и", "а", "но", "да", "нет", "не", "что", "как", "это", "так", "то", "же", "ли", "бы",
        "в", "во", "на", "с", "со", "к", "по", "у", "о", "об", "от", "до", "за", "из", "для",
        "я", "ты", "вы", "мы", "он", "она", "они", "мне", "меня", "тебя", "вас", "нас", "его",
        "её", "их", "мой", "твой", "ваш", "наш", "там", "тут", "здесь", "сейчас", "уже", "ещё",
        "ну", "вот", "просто", "очень", "вообще", "типа", "короче", "ок", "окей", "ладно",
    )
    private const val FILE = "agent.json"
    private const val MAX_MESSAGES = 100
}
