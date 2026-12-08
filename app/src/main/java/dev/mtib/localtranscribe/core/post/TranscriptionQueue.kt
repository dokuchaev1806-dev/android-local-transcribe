package dev.mtib.localtranscribe.core.post

import android.content.Context
import dev.mtib.localtranscribe.core.AppVisibility
import dev.mtib.localtranscribe.core.Diag
import dev.mtib.localtranscribe.core.RecordingController
import dev.mtib.localtranscribe.core.analysis.AnalysisQueue
import dev.mtib.localtranscribe.core.session.RecordingRepository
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
 * The queue behind the final transcription: every finished recording is decoded again properly and
 * only then analysed. Runs while the app is on screen and nothing is being recorded, one recording
 * at a time, and resumes where it stopped after a restart.
 */
object TranscriptionQueue {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val _pending = MutableStateFlow(0)
    val pending: StateFlow<Int> = _pending.asStateFlow()

    private val _working = MutableStateFlow<String?>(null)
    val working: StateFlow<String?> = _working.asStateFlow()

    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch { run(app) }
    }

    private suspend fun run(app: Context) {
        if (!AppVisibility.visible) return
        if (RecordingController.isRecording.value) return
        val repository = RecordingRepository(app)
        val transcriber = PostTranscriber(app)
        // Recent recordings only: a month of history would cost hours of decoding and a lot of
        // DeepSeek tokens in one go. Older ones keep their draft until asked for.
        val cutoff = System.currentTimeMillis() - RECENT_DAYS * DAY_MS
        val pending = repository.list()
            .filter { !transcriber.isDone(it.id) && it.meta.createdAt >= cutoff }
            .sortedByDescending { it.meta.createdAt }
        _pending.value = pending.size
        for (session in pending) {
            if (!AppVisibility.visible) break
            if (RecordingController.isRecording.value) break
            _working.value = session.id
            val started = System.currentTimeMillis()
            val ok = runCatching { transcriber.run(session) }.getOrElse { error ->
                Diag.log("post.fail", "id=${session.id} ${error.message ?: "ошибка"}")
                false
            }
            Diag.log("post.done", "id=${session.id} ok=$ok ms=${System.currentTimeMillis() - started}")
            _pending.value = (_pending.value - 1).coerceAtLeast(0)
            if (ok && AppVisibility.visible) AnalysisQueue.start(app)
            delay(300)
        }
        _working.value = null
    }

    private const val RECENT_DAYS = 3L
    private const val DAY_MS = 24 * 60 * 60 * 1000L
}
