package dev.mtib.localtranscribe.core.asr

import android.content.Context
import org.vosk.Model
import org.vosk.Recognizer

/**
 * Vosk, Russian-only. It cannot drift into English the way a multilingual model does, so it is the
 * second opinion for Parakeet: when Parakeet's phrase looks English, this one wins.
 */
class VoskEngine {
    private var model: Model? = null

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (model != null) return
        val dir = ModelInstaller.ensureInstalled(context).voskDir
        model = runCatching { Model(dir.absolutePath) }.getOrNull()
    }

    val isLoaded: Boolean get() = model != null

    /** Transcribes one speech segment; returns "" when the model is missing or decoding fails. */
    fun transcribe(samples: FloatArray): String {
        val current = model ?: return ""
        if (samples.isEmpty()) return ""
        return runCatching {
            val recognizer = Recognizer(current, SAMPLE_RATE)
            try {
                recognizer.acceptWaveForm(samples, samples.size)
                val json = recognizer.finalResult
                TEXT.find(json)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            } finally {
                recognizer.close()
            }
        }.getOrDefault("")
    }

    @Synchronized
    fun release() {
        model?.close()
        model = null
    }

    private companion object {
        const val SAMPLE_RATE = 16000f
        val TEXT = Regex("\"text\"\\s*:\\s*\"([^\"]*)\"")
    }
}
