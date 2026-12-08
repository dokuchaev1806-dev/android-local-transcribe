package dev.mtib.localtranscribe.core

import android.content.Context
import android.os.StatFs
import dev.mtib.localtranscribe.core.asr.TranscriptionEngine
import dev.mtib.localtranscribe.core.audio.AudioSource
import dev.mtib.localtranscribe.core.session.RecordingMeta
import dev.mtib.localtranscribe.core.session.SegmentMark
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
import kotlinx.coroutines.withContext
import dev.mtib.localtranscribe.core.analysis.AnalysisQueue
import dev.mtib.localtranscribe.core.audio.WavWriter
import java.util.Calendar
import kotlin.math.abs

/**
 * Single source of truth for an in-progress recording. Fed an [AudioSource], it drives the
 * [TranscriptionEngine], writes the WAV, exposes live UI state, and persists the finished session.
 *
 * In day mode ([dayMode]) capture never stops on its own: every [CHUNK_MS], and at midnight, the
 * running session is saved and a fresh one starts immediately, so one day is a chain of ordinary
 * recordings the rest of the app already knows how to list, play and analyze.
 */
object RecordingController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val engine = TranscriptionEngine()

    private var repository: RecordingRepository? = null
    private var appContext: Context? = null
    private var audioSource: AudioSource? = null
    private var sourceFactory: (() -> AudioSource)? = null
    private var wavWriter: WavWriter? = null
    private var currentId: String? = null
    private var startedAt: Long = 0L
    private var ticker: Job? = null
    private var dayBaseMs: Long = 0L
    private val preroll = ArrayDeque<ShortArray>()
    private var tailLeft = 0
    private var wasSpeaking = false
    private val writtenBlocks = mutableListOf<LongArray>()
    private var writtenSamples = 0L

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isPreparing = MutableStateFlow(false)
    val isPreparing: StateFlow<Boolean> = _isPreparing.asStateFlow()

    /** True from stop() until the session is fully written, so the UI can keep it visible. */
    private val _isFinalizing = MutableStateFlow(false)
    val isFinalizing: StateFlow<Boolean> = _isFinalizing.asStateFlow()

    /** True while day mode saves the finished chunk and opens the next one; the UI stays "active". */
    private val _isRollingOver = MutableStateFlow(false)
    val isRollingOver: StateFlow<Boolean> = _isRollingOver.asStateFlow()

    private val _dayMode = MutableStateFlow(false)
    val dayMode: StateFlow<Boolean> = _dayMode.asStateFlow()

    /** Recorded time today (saved chunks plus the one in progress), for the notification and UI. */
    private val _todayTotalMs = MutableStateFlow(0L)
    val todayTotalMs: StateFlow<Long> = _todayTotalMs.asStateFlow()

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _waveform = MutableStateFlow<List<Float>>(quietWaveform())
    val waveform: StateFlow<List<Float>> = _waveform.asStateFlow()

    /** Emits the id of the most recently saved session so lists can refresh the moment it lands. */
    private val _lastCompletedId = MutableStateFlow<String?>(null)
    val lastCompletedId: StateFlow<String?> = _lastCompletedId.asStateFlow()

    val committed: StateFlow<String> get() = engine.committed
    val pending: StateFlow<Boolean> get() = engine.pending

    private const val WAVEFORM_BARS = 96

    val isModelLoaded: Boolean get() = engine.isLoaded

    /** Loads the ASR models (extracting bundled assets on first run). Suspends; run before recording. */
    suspend fun prepare(context: Context) = withContext(Dispatchers.Default) {
        engine.ensureLoaded(context.applicationContext)
    }

    /** Day mode survives a process kill only as a flag the restarted service reads back. */
    fun storedDayMode(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_DAY_MODE, false)

    /** Turns day mode on or off and remembers it across restarts; it takes effect on the next start. */
    fun setDayMode(context: Context, enabled: Boolean) {
        _dayMode.value = enabled
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DAY_MODE, enabled).apply()
    }

    @Synchronized
    fun start(context: Context, source: () -> AudioSource, origin: String) {
        if (_isRollingOver.value) return
        startInternal(context, source, origin)
    }

    @Synchronized
    private fun startInternal(context: Context, source: () -> AudioSource, origin: String) {
        if (_isRecording.value || _isPreparing.value) return
        _isPreparing.value = true
        val app = context.applicationContext
        appContext = app
        engine.ensureLoaded(app)
        this.origin = origin
        sourceFactory = source
        val repo = repository ?: RecordingRepository(app).also { repository = it }

        dayBaseMs = if (_dayMode.value) repo.totalDurationSince(startOfToday()) else 0L
        _todayTotalMs.value = dayBaseMs

        val now = System.currentTimeMillis()
        val id = repo.newId(now)
        currentId = id
        startedAt = now
        wavWriter = WavWriter(repo.audioFile(id), TranscriptionEngine.SAMPLE_RATE)
        preroll.clear()
        tailLeft = 0
        wasSpeaking = false
        writtenBlocks.clear()
        writtenSamples = 0L
        // Pre-fill with a quiet history so bars scroll in from the right instead of growing in count.
        _waveform.value = quietWaveform()
        _level.value = 0f
        _elapsedMs.value = 0L

        Diag.log("rec.start", "id=$id")
        engine.begin(scope)
        val audio = source()
        audioSource = audio
        _isRecording.value = true
        _isPreparing.value = false
        audio.start(::onAudio)

        ticker = scope.launch {
            var sinceStorageCheck = 0
            while (_isRecording.value) {
                val nowMs = System.currentTimeMillis()
                val elapsed = nowMs - startedAt
                _elapsedMs.value = elapsed
                if (_dayMode.value) {
                    _todayTotalMs.value = dayBaseMs + elapsed
                    if (elapsed >= CHUNK_MS || !sameDay(startedAt, nowMs)) {
                        launchRollover()
                        break
                    }
                } else if (elapsed >= MAX_DURATION_MS) {
                    launchStop()
                    break
                }
                if (++sinceStorageCheck >= 50) { // ~every 5 s
                    sinceStorageCheck = 0
                    if (lowStorage()) {
                        launchStop()
                        break
                    }
                }
                delay(100)
            }
        }
    }

    private fun onAudio(samples: ShortArray, count: Int) {
        writeIfSpeech(samples, count)

        var peak = 0
        val floats = FloatArray(count)
        for (i in 0 until count) {
            val s = samples[i].toInt()
            if (abs(s) > peak) peak = abs(s)
            floats[i] = s / 32768f
        }
        val lvl = (peak / 32768f).coerceIn(0f, 1f)
        _level.value = lvl
        _waveform.value = (_waveform.value + lvl).takeLast(WAVEFORM_BARS)

        engine.submit(floats)
    }

    /**
     * Keeps only speech in the WAV: Silero VAD in the engine says whether the moment is speech, and a
     * short pre-roll buffer plus a tail keeps the first and last syllables. A day of listening ends up
     * tens of times smaller than the raw stream, and the transcript is unaffected.
     */
    private fun writeIfSpeech(samples: ShortArray, count: Int) {
        val speaking = engine.speechActive
        val writer = wavWriter
        if (writer != null) {
            when {
                speaking -> {
                    if (!wasSpeaking) flushPreroll(writer)
                    writeBlock(writer, samples, count)
                    tailLeft = TAIL_SAMPLES
                }
                tailLeft > 0 -> {
                    writeBlock(writer, samples, count)
                    tailLeft -= count
                }
                else -> rememberPreroll(samples, count)
            }
        }
        wasSpeaking = speaking
    }

    /** Writes a block and remembers which captured samples it holds, so phrases can be located. */
    private fun writeBlock(writer: WavWriter, samples: ShortArray, count: Int) {
        val fedStart = engine.fedSamples
        writer.write(samples, count)
        writtenBlocks.add(longArrayOf(fedStart, fedStart + count, writtenSamples))
        writtenSamples += count
    }

    /** Position in the written file (ms) of a captured sample, or null when it wasn't kept. */
    private fun wavMs(fedSample: Long): Long? {
        val block = writtenBlocks.firstOrNull { fedSample >= it[0] && fedSample < it[1] }
        val wavSample = if (block != null) {
            block[2] + (fedSample - block[0])
        } else {
            writtenBlocks.firstOrNull { it[0] >= fedSample }?.get(2) ?: return null
        }
        return wavSample * 1000 / TranscriptionEngine.SAMPLE_RATE
    }

    private fun rememberPreroll(samples: ShortArray, count: Int) {
        preroll.addLast(samples.copyOf(count))
        while (preroll.size > PREROLL_BLOCKS) preroll.removeFirst()
    }

    private fun flushPreroll(writer: WavWriter) {
        while (preroll.isNotEmpty()) {
            val block = preroll.removeFirst()
            writer.write(block, block.size)
            writtenSamples += block.size
        }
    }

    /** Stops capture, decodes the tail, persists the session, and returns its id (or null if none). */
    suspend fun stop(): String? {
        if (!_isRecording.value) return null
        _isRecording.value = false
        _isFinalizing.value = true
        val durationMs = System.currentTimeMillis() - startedAt
        _elapsedMs.value = durationMs
        try {
            ticker?.cancel()
            audioSource?.stop()
            audioSource = null
            engine.finish()
            wavWriter?.close()
            wavWriter = null
            _level.value = 0f

            val id = currentId ?: return null
            val repo = repository ?: return null
            val transcript = engine.committed.value.trim()
            val marks = engine.segments().mapNotNull { seg ->
                val start = wavMs(seg.startSample) ?: return@mapNotNull null
                val end = wavMs(seg.endSample) ?: (start + 1000)
                SegmentMark(text = seg.text, startMs = start, endMs = end)
            }
            repo.save(
                RecordingMeta(
                    id = id,
                    createdAt = startedAt,
                    durationMs = durationMs,
                    sampleRate = TranscriptionEngine.SAMPLE_RATE,
                    origin = origin,
                ),
                transcript,
            )
            repo.saveSegments(id, marks)
            val alt = engine.altSegments()
            if (alt.isNotEmpty()) {
                repo.saveAltTranscript(
                    id,
                    alt.joinToString("\n\n") {
                        "parakeet: ${it.parakeet}\nvosk: ${it.vosk}\nchosen: ${it.chosen}"
                    },
                )
            }
            Diag.log(
                "rec.stop",
                "id=$id dur=${durationMs}ms text=${transcript.length} segs=${marks.size} audio=${repo.audioFile(id).length()}B",
            )
            if (transcript.isBlank()) {
                Diag.log("rec.empty", "id=$id audio=${repo.audioFile(id).length()}B")
                val audioBytes = repo.audioFile(id).length()
                if (audioBytes < MIN_KEEP_BYTES) {
                    repo.delete(id)
                    Diag.log("rec.dropped", "id=$id audio=${audioBytes}B")
                    currentId = null
                    _lastCompletedId.value = null
                    return null
                }
            }
            currentId = null
            _lastCompletedId.value = id
            if (AppVisibility.visible) appContext?.let { dev.mtib.localtranscribe.core.post.TranscriptionQueue.start(it) }
            return id
        } finally {
            _isFinalizing.value = false
        }
    }

    private fun quietWaveform(): List<Float> = List(WAVEFORM_BARS) { 0f }

    private fun lowStorage(): Boolean {
        val ctx = appContext ?: return false
        return runCatching {
            StatFs(ctx.filesDir.absolutePath).availableBytes < MIN_FREE_BYTES
        }.getOrDefault(false)
    }

    /** Auto-stop guards so a forgotten recording can't run forever or fill storage. */
    private const val MAX_DURATION_MS = 6L * 60 * 60 * 1000
    private const val MIN_FREE_BYTES = 200L * 1024 * 1024

    /** Day mode saves a chunk this often so a crash or a killed process loses at most one chunk. */
    private const val CHUNK_MS = 30L * 60 * 1000

    /** Speech-only audio: half a second of pre-roll so the first syllable isn't clipped. */
    private const val PREROLL_BLOCKS = 5
    data class SelfTestReport(val parakeet: String, val vosk: String, val speaker: String)

    /** Runs the same clip through both recognisers and the speaker model; null while recording. */
    fun selfTest(context: Context, samples: FloatArray): SelfTestReport? {
        if (_isRecording.value || _isPreparing.value) return null
        return runCatching {
            engine.ensureLoaded(context.applicationContext)
            SelfTestReport(
                parakeet = engine.transcribeSamples(samples).trim(),
                vosk = engine.transcribeVoskSamples(samples).trim(),
                speaker = engine.speakerProbe(samples),
            )
        }.getOrNull()
    }

    private const val TAIL_SAMPLES = 6_400

    /** A chunk with no text and less audio than this is noise, not a recording. */
    private const val MIN_KEEP_BYTES = 160_000L

    private var origin: String = "phone"

    fun launchStop(onDone: (String?) -> Unit = {}) {
        scope.launch {
            val id = stop()
            onDone(id)
        }
    }

    /**
     * Saves the current chunk and starts the next one without a gap in the foreground service.
     * Skipped if the user stopped the recording first, so a stop always wins over a rollover.
     */
    private fun launchRollover() {
        if (_isRollingOver.value) return
        _isRollingOver.value = true
        scope.launch {
            try {
                stop()
                val ctx = appContext
                val factory = sourceFactory
                if (_dayMode.value && ctx != null && factory != null) {
                    startInternal(ctx, factory, origin)
                    if (!_dayMode.value) stop()
                }
            } finally {
                _isRollingOver.value = false
            }
        }
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val left = Calendar.getInstance().apply { timeInMillis = a }
        val right = Calendar.getInstance().apply { timeInMillis = b }
        return left.get(Calendar.YEAR) == right.get(Calendar.YEAR) &&
            left.get(Calendar.DAY_OF_YEAR) == right.get(Calendar.DAY_OF_YEAR)
    }

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private const val PREFS = "recording_prefs"
    private const val KEY_DAY_MODE = "day_mode"
}
