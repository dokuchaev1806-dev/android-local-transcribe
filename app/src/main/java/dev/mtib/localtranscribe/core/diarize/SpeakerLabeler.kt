package dev.mtib.localtranscribe.core.diarize

import android.content.Context
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dev.mtib.localtranscribe.core.asr.ModelInstaller

/**
 * Turns a phrase into a voice fingerprint: a vector of the timbre, independent of the words.
 * Runs entirely on the phone; a phrase needs at least half a second to be worth fingerprinting.
 */
class SpeakerLabeler {
    private var extractor: SpeakerEmbeddingExtractor? = null

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (extractor != null) return
        val model = ModelInstaller.ensureInstalled(context).speakerModel
        extractor = runCatching {
            SpeakerEmbeddingExtractor(
                assetManager = null,
                config = SpeakerEmbeddingExtractorConfig(model = model, numThreads = 1),
            )
        }.getOrNull()
    }

    fun isReady(): Boolean = extractor != null

    fun embedding(samples: FloatArray): FloatArray? {
        val current = extractor ?: return null
        if (samples.size < MIN_SAMPLES) return null
        return runCatching {
            val stream = current.createStream()
            try {
                stream.acceptWaveform(samples, SAMPLE_RATE)
                stream.inputFinished()
                current.compute(stream)
            } finally {
                stream.release()
            }
        }.getOrNull()
    }

    @Synchronized
    fun release() {
        runCatching { extractor?.release() }
        extractor = null
    }

    private companion object {
        const val SAMPLE_RATE = 16000
        const val MIN_SAMPLES = 8000 // 0.5 s
    }
}
