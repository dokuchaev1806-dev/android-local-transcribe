package dev.mtib.localtranscribe.core.asr

import android.content.Context
import dev.mtib.localtranscribe.BuildConfig
import dev.mtib.localtranscribe.core.Diag
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * On-device speech-to-text: Parakeet-TDT v3 ([OfflineRecognizer]) segmented by Silero [Vad].
 * Audio capture calls [submit] from any thread; a dedicated coroutine runs VAD + decoding so
 * inference never blocks the microphone. Each speech segment is decoded once, on finalize, into
 * [committed]. [pending] is true while speech is being captured but not yet committed, so the UI
 * can show an unobtrusive indicator instead of a churning live preview.
 */
class TranscriptionEngine {
    private var recognizer: OfflineRecognizer? = null
    private var vad: Vad? = null
    private var vadModelPath: String = ""
    private val vosk = VoskEngine()
    private val labeler = dev.mtib.localtranscribe.core.diarize.SpeakerLabeler()
    private var clusters = dev.mtib.localtranscribe.core.diarize.SpeakerClusters()

    private val _committed = MutableStateFlow("")
    val committed: StateFlow<String> = _committed.asStateFlow()

    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    /** True while the VAD hears speech; the recorder uses it to keep silence out of the WAV. */
    @Volatile
    var speechActive: Boolean = false
        private set

    /** A decoded phrase and where it sat in the captured stream, in samples. */
    data class SpeechSegment(val text: String, val startSample: Long, val endSample: Long)

    private val segmentLog = java.util.Collections.synchronizedList(mutableListOf<SpeechSegment>())

    /** Samples handed to the engine since [begin]; the audio thread is the only writer. */
    @Volatile
    var fedSamples: Long = 0L
        private set

    fun segments(): List<SpeechSegment> = synchronized(segmentLog) { segmentLog.toList() }

    /** Both recognitions of one phrase, kept for comparison: who heard what. */
    data class AltSegment(val parakeet: String, val vosk: String, val chosen: String)

    private val altLog = java.util.Collections.synchronizedList(mutableListOf<AltSegment>())

    fun altSegments(): List<AltSegment> = synchronized(altLog) { altLog.toList() }

    private var channel: Channel<FloatArray>? = null
    private var job: Job? = null

    val isLoaded: Boolean get() = recognizer != null

    /** Loads the models from disk (extracting bundled assets on first call). Heavy; call off the UI thread. */
    @Synchronized
    fun ensureLoaded(context: Context) {
        if (recognizer != null) return
        val m = ModelInstaller.ensureInstalled(context)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        recognizer = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = m.parakeetEncoder,
                        decoder = m.parakeetDecoder,
                        joiner = m.parakeetJoiner,
                    ),
                    tokens = m.parakeetTokens,
                    modelType = "nemo_transducer",
                    numThreads = threads,
                    provider = BuildConfig.ASR_PROVIDER,
                ),
                decodingMethod = "greedy_search",
            ),
        )
        runCatching { vosk.ensureLoaded(context) }
        runCatching { labeler.ensureLoaded(context) }
        Diag.log(
            "asr.init",
            "parakeet=ok vosk=${vosk.isLoaded} speaker=${labeler.isReady()} provider=${BuildConfig.ASR_PROVIDER}",
        )
        vadModelPath = m.vad
        vad = buildVad(m.vad)
    }

    /** Starts a fresh transcription session; launches the inference consumer on [scope]. */
    fun begin(scope: CoroutineScope) {
        val v = vad ?: error("Engine not loaded")
        v.reset()
        v.clear()
        _committed.value = ""
        _pending.value = false
        synchronized(segmentLog) { segmentLog.clear() }
        synchronized(altLog) { altLog.clear() }
        clusters = dev.mtib.localtranscribe.core.diarize.SpeakerClusters()
        fedSamples = 0L
        val ch = Channel<FloatArray>(capacity = Channel.UNLIMITED)
        channel = ch
        job = scope.launch(Dispatchers.Default) { consume(ch) }
    }

    /** Feeds 16 kHz mono float samples [-1, 1]. Safe to call from the audio thread. */
    fun submit(samples: FloatArray) {
        fedSamples += samples.size
        channel?.trySend(samples)
    }

    /** Signals end of audio and waits for the tail to be decoded. */
    suspend fun finish() {
        channel?.close()
        job?.join()
        channel = null
        job = null
    }

    private suspend fun consume(ch: Channel<FloatArray>) {
        val v = vad ?: return
        var carry = FloatArray(0)

        fun process(block: FloatArray) {
            val combined = if (carry.isEmpty()) block else carry + block
            var offset = 0
            while (offset + WINDOW_SIZE <= combined.size) {
                v.acceptWaveform(combined.copyOfRange(offset, offset + WINDOW_SIZE))
                offset += WINDOW_SIZE
            }
            carry = if (offset < combined.size) combined.copyOfRange(offset, combined.size) else FloatArray(0)
            drainSegments(v)
            _pending.value = v.isSpeechDetected()
            speechActive = v.isSpeechDetected()
        }

        for (block in ch) {
            process(block)
            while (true) {
                val more = ch.tryReceive().getOrNull() ?: break
                process(more)
            }
        }

        if (carry.isNotEmpty()) {
            v.acceptWaveform(carry + FloatArray(WINDOW_SIZE - carry.size))
        }
        v.flush()
        drainSegments(v)
        _pending.value = false
        speechActive = false
    }

    private fun drainSegments(v: Vad) {
        while (!v.empty()) {
            val segment = v.front()
            v.pop()
            val parakeet = decode(segment.samples).trim()
            val voskText = runCatching { vosk.transcribe(segment.samples) }.getOrDefault("").trim()
            val text = pickText(parakeet, voskText)
            val speaker = runCatching {
                labeler.embedding(segment.samples)?.let { clusters.assign(it) }
            }.getOrNull()
            val labelled = if (speaker != null && text.isNotEmpty()) "$speaker: $text" else text
            if (parakeet.isNotEmpty() || voskText.isNotEmpty()) {
                altLog.add(AltSegment(parakeet, voskText, labelled))
            }
            if (labelled.isNotEmpty()) {
                val current = _committed.value
                _committed.value = if (current.isEmpty()) labelled else "$current $labelled"
                val end = fedSamples
                segmentLog.add(
                    SpeechSegment(
                        text = labelled,
                        startSample = (end - segment.samples.size).coerceAtLeast(0L),
                        endSample = end,
                    ),
                )
            }
        }
    }

    /**
     * Parakeet is multilingual and drifts into English on noisy Russian speech; Vosk is Russian-only.
     * When the primary answer is largely Latin and the alternative is not, the alternative wins.
     */
    private fun pickText(primary: String, alternative: String): String {
        if (primary.isBlank()) return alternative
        if (alternative.isBlank()) return cleanup(primary)
        val primaryLatin = latinShare(primary)
        val alternativeLatin = latinShare(alternative)
        val chosen = when {
            // Parakeet stayed in Russian — nothing to fix.
            primaryLatin == 0.0 -> primary
            // Vosk is Russian by design: even one English word Parakeet invented is a reason to switch,
            // as long as Vosk heard a comparable amount of speech instead of dropping the phrase.
            alternativeLatin < primaryLatin && wordCount(alternative) * 2 >= wordCount(primary) -> alternative
            else -> primary
        }
        return cleanup(chosen)
    }

    /** Drops stray one- and two-letter Latin fragments ("Mm", "Th") Parakeet leaves on noise. */
    private fun cleanup(text: String): String {
        val words = text.split(' ')
        val kept = words.filter { word ->
            val trimmed = word.trim('.', ',', '!', '?', '-', '…', ' ')
            trimmed.length > 2 || !trimmed.all { it.code < 128 } || trimmed.lowercase() in LATIN_KEEP
        }
        return kept.joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("\\s+([.,!?…])")) { it.groupValues[1] }
            .trim()
    }

    private fun wordCount(text: String): Int = text.split(NON_LETTER).count { it.length > 1 }

    private fun latinShare(text: String): Double {
        val words = text.split(NON_LETTER).filter { it.length > 1 }
        if (words.isEmpty()) return 0.0
        return words.count { word -> word.all { it.code < 128 } }.toDouble() / words.size
    }

    /** One phrase of a finished recording: both recognitions, the pick, and who said it. */
    data class BatchSegment(
        val startSample: Long,
        val endSample: Long,
        val speaker: String?,
        val parakeet: String,
        val vosk: String,
        val chosen: String,
        val samples: FloatArray = FloatArray(0),
    )

    /**
     * Decodes a finished recording in one pass: the VAD finds the phrases and both recognisers read
     * each of them. Runs off the audio thread, so the recording itself is untouched.
     */
    fun transcribeBatch(samples: FloatArray): List<BatchSegment> {
        if (samples.isEmpty() || recognizer == null) return emptyList()
        if (vadModelPath.isEmpty()) return emptyList()
        clusters = dev.mtib.localtranscribe.core.diarize.SpeakerClusters()
        val local = buildVad(vadModelPath)
        val out = mutableListOf<BatchSegment>()
        var fed = 0L

        fun drain() {
            while (!local.empty()) {
                val segment = local.front()
                local.pop()
                val end = fed
                val start = (end - segment.samples.size).coerceAtLeast(0)
                val parakeet = decode(segment.samples).trim()
                val voskText = runCatching { vosk.transcribe(segment.samples) }.getOrDefault("").trim()
                val chosen = pickText(parakeet, voskText)
                val speaker = runCatching {
                    labeler.embedding(segment.samples)?.let { clusters.assign(it) }
                }.getOrNull()
                if (chosen.isNotEmpty()) {
                    out.add(BatchSegment(start, end, speaker, parakeet, voskText, chosen, segment.samples))
                }
            }
        }

        var offset = 0
        while (offset < samples.size) {
            val count = minOf(WINDOW_SIZE, samples.size - offset)
            local.acceptWaveform(samples.copyOfRange(offset, offset + count))
            fed += count
            offset += count
            drain()
        }
        local.flush()
        drain()
        local.release()
        return out
    }

    private fun buildVad(modelPath: String): Vad = Vad(
        config = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = modelPath,
                threshold = 0.5f,
                minSilenceDuration = 0.5f,
                minSpeechDuration = 0.3f,
                windowSize = WINDOW_SIZE,
                maxSpeechDuration = 15.0f,
            ),
            sampleRate = SAMPLE_RATE,
            numThreads = 1,
        ),
    )

    /** One-shot decode of a whole clip (16 kHz mono). Used by tests and any batch path. */
    fun transcribeSamples(samples: FloatArray): String = decode(samples)

    /** Same clip through Vosk, for the self test. */
    fun transcribeVoskSamples(samples: FloatArray): String = runCatching { vosk.transcribe(samples) }.getOrDefault("")

    /** Whether a speaker fingerprint can be computed, and how many numbers it holds. */
    fun speakerProbe(samples: FloatArray): String {
        val vector = runCatching { labeler.embedding(samples) }.getOrNull()
        return if (vector == null) "не получился" else "ок, ${vector.size} чисел"
    }

    private fun decode(samples: FloatArray): String {
        if (samples.isEmpty()) return ""
        val r = recognizer ?: return ""
        val stream = r.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            r.decode(stream)
            r.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    fun release() {
        vosk.release()
        labeler.release()
        recognizer?.release()
        vad?.release()
        recognizer = null
        vad = null
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val WINDOW_SIZE = 512
        private val NON_LETTER = Regex("[^\\p{L}]+")

        /** Short Latin words that are normal in Russian speech. */
        private val LATIN_KEEP = setOf("ok", "no", "tv", "up", "ai", "it", "usb", "hd")
    }
}
