package dev.mtib.localtranscribe.core.post

import android.content.Context
import dev.mtib.localtranscribe.core.Diag
import dev.mtib.localtranscribe.core.analysis.ApiKeyStore
import dev.mtib.localtranscribe.core.analysis.DeepSeekClient
import dev.mtib.localtranscribe.core.asr.TranscriptionEngine
import dev.mtib.localtranscribe.core.asr.WhisperEngine
import dev.mtib.localtranscribe.core.audio.WavReader
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.session.RecordingSession
import dev.mtib.localtranscribe.core.session.SegmentMark
import java.io.File
import java.util.Locale

/**
 * The final pass over a finished recording. The live text is only a draft: here the whole WAV is
 * decoded again by both recognisers, the phrases they disagree on are settled by DeepSeek, and the
 * result is written as a readable document with time, speaker and text.
 */
class PostTranscriber(context: Context) {
    private val app = context.applicationContext
    private val repository = RecordingRepository(app)

    fun isDone(id: String): Boolean = marker(id).exists()

    /** Returns true when a new final transcript was written. */
    fun run(session: RecordingSession): Boolean {
        val audio = repository.audioFile(session.id)
        if (!audio.exists()) {
            markDone(session.id, "нет аудио")
            return false
        }
        val samples = WavReader.readAll(audio)
        if (samples.isEmpty()) {
            markDone(session.id, "пустой wav")
            return false
        }

        val engine = TranscriptionEngine()
        val segments = try {
            engine.ensureLoaded(app)
            engine.transcribeBatch(samples)
        } finally {
            runCatching { engine.release() }
        }
        if (segments.isEmpty()) {
            markDone(session.id, "речь не найдена")
            return false
        }

        val merged = settleDisputes(segments)
        val lines = segments.map { segment ->
            val text = merged[segment.startSample] ?: segment.chosen
            val stamp = clock(segment.startSample)
            val who = segment.speaker
            if (who == null) "[$stamp] $text" else "[$stamp] $who: $text"
        }
        val transcript = lines.joinToString("\n")

        repository.save(session.meta, transcript)
        repository.saveSegments(
            session.id,
            segments.map { segment ->
                SegmentMark(
                    text = merged[segment.startSample] ?: segment.chosen,
                    startMs = segment.startSample * 1000 / TranscriptionEngine.SAMPLE_RATE,
                    endMs = segment.endSample * 1000 / TranscriptionEngine.SAMPLE_RATE,
                )
            },
        )
        repository.saveAltTranscript(
            session.id,
            segments.joinToString("\n\n") { segment ->
                "parakeet: ${segment.parakeet}\nvosk: ${segment.vosk}\nfinal: ${merged[segment.startSample] ?: segment.chosen}"
            },
        )
        markDone(session.id, "ok, фраз=${segments.size}, спорных=${merged.size}")
        Diag.log(
            "post.ok",
            "id=${session.id} segs=${segments.size} settled=${merged.size} chars=${transcript.length}",
        )
        return true
    }

    /** Asks DeepSeek about the phrases where the recognisers disagree; keyed by start sample. */
    private fun settleDisputes(segments: List<TranscriptionEngine.BatchSegment>): Map<Long, String> {
        val key = ApiKeyStore.load(app)
        if (key.isNullOrBlank()) return emptyMap()
        val disputed = segments.filter { it.parakeet.isNotBlank() && it.vosk.isNotBlank() }
            .filter { normalise(it.parakeet) != normalise(it.vosk) }
        if (disputed.isEmpty()) return emptyMap()
        // A third, independent reading only for the phrases that are already in doubt, so the slow
        // model pays for the disagreement and not for the whole day.
        val whisper = WhisperEngine()
        val third: Map<Int, String> = runCatching {
            if (!whisper.ensureLoaded(app)) {
                emptyMap()
            } else {
                disputed.mapIndexedNotNull { position, segment ->
                    val text = whisper.transcribe(segment.samples).trim()
                    if (text.isEmpty()) null else position to text
                }.toMap()
            }
        }.getOrElse { emptyMap() }
        runCatching { whisper.release() }
        Diag.log("post.third", "disputed=${disputed.size} whisper=${third.size}")
        val settled = runCatching {
            DeepSeekClient.mergeLines(
                apiKey = key,
                model = ApiKeyStore.model(app),
                items = disputed.mapIndexed { position, segment ->
                    DeepSeekClient.MergeItem(
                        index = position,
                        parakeet = segment.parakeet,
                        vosk = segment.vosk,
                        whisper = third[position] ?: "",
                    )
                },
                endpoint = ApiKeyStore.endpoint(app),
            )
        }.getOrElse { error ->
            Diag.log("post.merge_fail", error.message ?: "ошибка")
            emptyMap()
        }
        val result = mutableMapOf<Long, String>()
        for ((position, text) in settled) {
            disputed.getOrNull(position)?.let { result[it.startSample] = text }
        }
        return result
    }

    private fun normalise(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    private fun clock(samples: Long): String {
        val total = samples * 1000 / TranscriptionEngine.SAMPLE_RATE / 1000
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
        }
    }

    private fun marker(id: String): File = File(repository.sessionDir(id), MARKER)

    private fun markDone(id: String, detail: String) {
        runCatching { marker(id).writeText("$detail\n") }
    }

    private companion object {
        const val MARKER = "post.txt"
    }
}
