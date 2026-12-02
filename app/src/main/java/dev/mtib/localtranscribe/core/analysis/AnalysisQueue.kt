package dev.mtib.localtranscribe.core.analysis

import android.content.Context
import dev.mtib.localtranscribe.core.Diag
import dev.mtib.localtranscribe.core.export.ExportWriter
import dev.mtib.localtranscribe.core.memory.MemoryStore
import dev.mtib.localtranscribe.core.notion.NotionSync
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.tasks.TaskStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Analyzes saved recordings one at a time, oldest first, while the app (or its recording service) is
 * alive. Work is resumable by design: a finished recording gets recordings/<id>/analysis.json, so a
 * process kill or a failed request just means the next run picks up where this one stopped.
 */
object AnalysisQueue {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var appContext: Context? = null

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /** The id analyzed last, so lists can refresh the moment new notes land. */
    private val _lastAnalyzedId = MutableStateFlow<String?>(null)
    val lastAnalyzedId: StateFlow<String?> = _lastAnalyzedId.asStateFlow()

    sealed interface State {
        data object Idle : State
        data class Running(val done: Int, val total: Int) : State
        data object NoKey : State
        data class Failed(val message: String) : State
    }

    /** Starts or resumes the queue; safe to call on every app start and after each saved recording. */
    fun start(context: Context) {
        appContext = context.applicationContext
        if (job?.isActive == true) return
        job = scope.launch { run() }
    }

    /** Stops processing when the app leaves the screen; the checkpoint makes resuming free. */
    fun stop() {
        job?.cancel()
        job = null
        _state.value = State.Idle
    }

    private suspend fun run() {
        val ctx = appContext ?: return
        val storedKey = ApiKeyStore.load(ctx)
        if (storedKey.isNullOrBlank() && ApiKeyStore.isDefaultServer(ctx)) {
            _state.value = State.NoKey
            return
        }
        val apiKey = storedKey.orEmpty()
        val model = ApiKeyStore.model(ctx)
        val repository = RecordingRepository(ctx)
        val store = AnalysisStore(ctx)
        val memory = MemoryStore(ctx)
        val taskStore = TaskStore(ctx)

        val pending = repository.list()
            .filter { it.transcript.isNotBlank() }
            .filter {
                val record = store.get(it.id)
                record == null || record.mayRetry
            }
            .reversed()

        if (pending.isEmpty()) {
            _state.value = State.Idle
            return
        }

        var done = 0
        var analyzed = 0
        for (session in pending) {
            _state.value = State.Running(done = done, total = pending.size)
            try {
                val analysis = DeepSeekClient.analyze(
                    apiKey = apiKey,
                    model = model,
                    transcript = session.transcript,
                    known = memory.recentForPrompt(),
                    openTasks = taskStore.openTexts(),
                    recordedAt = session.meta.createdAt,
                    endpoint = ApiKeyStore.endpoint(ctx),
                )
                store.recordSuccess(session.id, analysis)
                memory.add(analysis.facts, session.id)
                taskStore.sync()
                taskStore.applyCompletions(analysis.completed)
                NotionSync.push(ctx)
                Diag.log("ai.ok", "id=${session.id} topics=${analysis.topics.size} tasks=${analysis.tasks.size}")
                analyzed++
                done++
                _lastAnalyzedId.value = session.id
            } catch (e: DeepSeekClient.Failure) {
                Diag.log("ai.fail", "id=${session.id} ${e.message}")
                store.recordFailure(session.id, store.get(session.id), e.message ?: "Ошибка разбора")
                if (!e.retryable) {
                    publish(ctx, analyzed)
                    _state.value = State.Failed(e.message ?: "Ошибка разбора")
                    return
                }
                delay(RETRY_DELAY_MS)
                continue
            }
            delay(BETWEEN_REQUESTS_MS)
        }
        publish(ctx, analyzed)
        _state.value = State.Idle
    }

    /** Writes the readable copies under Download/Запись after a batch, so they track the analysis. */
    private fun publish(context: Context, analyzed: Int) {
        if (analyzed == 0) return
        runCatching { ExportWriter.exportAll(context) }
    }

    private const val BETWEEN_REQUESTS_MS = 1_500L
    private const val RETRY_DELAY_MS = 5_000L
}
