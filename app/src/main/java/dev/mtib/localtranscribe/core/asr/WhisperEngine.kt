package dev.mtib.localtranscribe.core.asr

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import dev.mtib.localtranscribe.BuildConfig
import java.io.File

/**
 * Whisper as the third opinion. It is slower than Parakeet, so it is never asked to read a whole
 * day: only the phrases where Parakeet and Vosk disagree, where a third reading is worth the time.
 * If its files are not on disk the rest of the app works as before.
 */
class WhisperEngine {
    private var recognizer: OfflineRecognizer? = null

    val isLoaded: Boolean get() = recognizer != null

    @Synchronized
    fun ensureLoaded(context: Context): Boolean {
        if (recognizer != null) return true
        val models = ModelInstaller.ensureInstalled(context)
        if (!File(models.whisperEncoder).exists() || !File(models.whisperDecoder).exists()) return false
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        return runCatching {
            recognizer = OfflineRecognizer(
                config = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = TranscriptionEngine.SAMPLE_RATE, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = models.whisperEncoder,
                            decoder = models.whisperDecoder,
                            language = "ru",
                            task = "transcribe",
                        ),
                        tokens = models.whisperTokens,
                        modelType = "whisper",
                        numThreads = threads,
                        provider = BuildConfig.ASR_PROVIDER,
                    ),
                    decodingMethod = "greedy_search",
                ),
            )
            true
        }.getOrDefault(false)
    }

    fun transcribe(samples: FloatArray): String {
        val engine = recognizer ?: return ""
        return runCatching {
            val stream = engine.createStream()
            stream.acceptWaveform(samples, TranscriptionEngine.SAMPLE_RATE)
            engine.decode(stream)
            val text = engine.getResult(stream).text
            stream.release()
            text.trim()
        }.getOrDefault("")
    }

    @Synchronized
    fun release() {
        runCatching { recognizer?.release() }
        recognizer = null
    }
}
