package dev.mtib.localtranscribe.core.session

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File

/** File-backed store of recordings under filesDir/recordings/<id>/{audio.wav,transcript.txt,meta.json}. */
class RecordingRepository(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(context.filesDir, "recordings").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun sessionDir(id: String): File = File(root, id).apply { mkdirs() }
    fun audioFile(id: String): File = File(sessionDir(id), "audio.wav")
    fun transcriptFile(id: String): File = File(sessionDir(id), "transcript.txt")
    private fun segmentsFile(id: String): File = File(sessionDir(id), "segments.json")
    private fun metaFile(id: String): File = File(sessionDir(id), "meta.json")

    fun newId(now: Long): String = "rec-$now"

    fun save(meta: RecordingMeta, transcript: String) {
        writeMeta(meta)
        transcriptFile(meta.id).writeText(transcript)
    }

    private fun writeMeta(meta: RecordingMeta) {
        metaFile(meta.id).writeText(json.encodeToString(RecordingMeta.serializer(), meta))
    }

    fun get(id: String): RecordingSession? {
        val metaFile = metaFile(id)
        if (!metaFile.exists()) return null
        val meta = runCatching {
            json.decodeFromString(RecordingMeta.serializer(), metaFile.readText())
        }.getOrNull() ?: return null
        val transcript = transcriptFile(id).let { if (it.exists()) it.readText() else "" }
        return RecordingSession(meta, transcript)
    }

    fun list(): List<RecordingSession> =
        (root.listFiles { f -> f.isDirectory }?.toList() ?: emptyList())
            .mapNotNull { get(it.name) }
            .sortedByDescending { it.meta.createdAt }

    /** Total recorded time of sessions that started at or after [sinceMs]; used for "today". */
    fun totalDurationSince(sinceMs: Long): Long = list()
        .filter { it.meta.createdAt >= sinceMs }
        .sumOf { it.meta.durationMs }

    /** Bytes of audio still on disk; transcripts are tiny and not counted. */
    fun audioBytes(): Long =
        root.listFiles { f -> f.isDirectory }?.sumOf { audioFile(it.name).length() } ?: 0L

    /**
     * Deletes the WAV of sessions older than [keepDays], keeping transcript and metadata, so a long
     * day-mode history doesn't fill the phone. Runs at most once per [PRUNE_INTERVAL_MS].
     * Returns the number of recordings whose audio was removed.
     */
    fun pruneOldAudio(keepDays: Int = AUDIO_RETENTION_DAYS): Int {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_LAST_PRUNE, 0L) < PRUNE_INTERVAL_MS) return 0
        val cutoffMs = now - keepDays * DAY_MS
        var removed = 0
        for (session in list()) {
            if (session.meta.createdAt >= cutoffMs || session.meta.audioDeleted) continue
            val audio = audioFile(session.id)
            if (!audio.exists()) continue
            if (audio.delete()) {
                writeMeta(session.meta.copy(audioDeleted = true))
                removed++
            }
        }
        prefs.edit().putLong(KEY_LAST_PRUNE, now).apply()
        return removed
    }

    fun saveSegments(id: String, segments: List<SegmentMark>) {
        if (segments.isEmpty()) return
        val serializer = kotlinx.serialization.builtins.ListSerializer(SegmentMark.serializer())
        segmentsFile(id).writeText(json.encodeToString(serializer, segments))
    }

    fun getSegments(id: String): List<SegmentMark> {
        val file = segmentsFile(id)
        if (!file.exists()) return emptyList()
        return runCatching {
            val serializer = kotlinx.serialization.builtins.ListSerializer(SegmentMark.serializer())
            json.decodeFromString(serializer, file.readText())
        }.getOrDefault(emptyList())
    }

    fun saveAltTranscript(id: String, text: String) {
        File(sessionDir(id), "transcript-alt.txt").writeText(text)
    }

    /** Replaces a recording's transcript after a manual fix. */
    fun updateTranscript(id: String, text: String) {
        transcriptFile(id).writeText(text)
    }

    fun delete(id: String) {
        dev.mtib.localtranscribe.core.Diag.log("rec.delete", id)
        sessionDir(id).deleteRecursively()
    }

    private companion object {
        const val PREFS = "recording_prefs"
        const val KEY_LAST_PRUNE = "last_audio_prune"
        const val PRUNE_INTERVAL_MS = 12L * 60 * 60 * 1000
        const val DAY_MS = 24L * 60 * 60 * 1000

        /** Audio older than this is pruned; the transcript is kept forever. */
        const val AUDIO_RETENTION_DAYS = 7
    }
}
