package dev.mtib.localtranscribe.core.asr

import android.content.Context
import dev.mtib.localtranscribe.core.Diag
import dev.mtib.localtranscribe.core.RecordingController
import dev.mtib.localtranscribe.core.session.RecordingRepository
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Proves the models are actually loaded and hearing: takes the newest recording, decodes the same
 * ten seconds with Parakeet and Vosk, and fingerprints the voice. The answer is shown in settings
 * and written to the log, so "bad quality" and "model not loaded" can be told apart. It reuses the
 * already-loaded models instead of loading a second copy of Parakeet (which would not fit in RAM).
 */
object EngineSelfTest {
    data class Result(
        val sampledSeconds: Int,
        val parakeet: String,
        val vosk: String,
        val speaker: String,
        val whisper: String,
    )

    fun run(context: Context): Result {
        val repository = RecordingRepository(context)
        val session = repository.list().firstOrNull()
            ?: return Result(0, "нет записей", "нет записей", "нет аудио", "нет аудио")
        val samples = readPcm(repository.audioFile(session.id), MAX_SECONDS)
        if (samples.isEmpty()) return Result(0, "нет аудио", "нет аудио", "нет аудио", "нет аудио")
        val report = RecordingController.selfTest(context, samples)
            ?: return Result(
                samples.size / TranscriptionEngine.SAMPLE_RATE,
                "идёт запись",
                "идёт запись",
                "идёт запись",
                "идёт запись",
            )
        val whisper = WhisperEngine()
        val whisperLoaded = runCatching { whisper.ensureLoaded(context) }.getOrDefault(false)
        val whisperText = if (whisperLoaded) runCatching { whisper.transcribe(samples) }.getOrDefault("") else ""
        runCatching { whisper.release() }
        val result = Result(
            sampledSeconds = samples.size / TranscriptionEngine.SAMPLE_RATE,
            parakeet = report.parakeet.ifBlank { "пусто" },
            vosk = report.vosk.ifBlank { "пусто" },
            speaker = report.speaker,
            whisper = if (whisperText.isNotBlank()) whisperText else if (whisperLoaded) "пусто" else "модель не установлена",
        )
        Diag.log(
            "asr.test",
            "id=${session.id} ${result.sampledSeconds}s parakeet=${result.parakeet.take(80)} " +
                "| vosk=${result.vosk.take(80)} | speaker=${result.speaker}",
        )
        return result
    }

    /** First [seconds] of a 16-bit mono WAV, as float samples in [-1, 1]. */
    fun readPcm(file: File, seconds: Int): FloatArray {
        if (!file.exists()) return FloatArray(0)
        return runCatching {
            val bytes = file.readBytes()
            if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF") return FloatArray(0)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var offset = 12
            while (offset + 8 <= bytes.size) {
                val id = String(bytes, offset, 4)
                val size = buffer.getInt(offset + 4)
                if (id == "data") {
                    val start = offset + 8
                    val available = minOf(size, bytes.size - start)
                    val limit = minOf(available, seconds * TranscriptionEngine.SAMPLE_RATE * 2)
                    val count = limit / 2
                    val out = FloatArray(count)
                    for (i in 0 until count) {
                        out[i] = buffer.getShort(start + i * 2) / 32768f
                    }
                    return out
                }
                if (size <= 0) break
                offset += 8 + size
            }
            FloatArray(0)
        }.getOrDefault(FloatArray(0))
    }

    private const val MAX_SECONDS = 10
}
