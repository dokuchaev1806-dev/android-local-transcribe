package dev.mtib.localtranscribe.core.analysis

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File

/** Reads and writes recordings/<id>/analysis.json; absence of the file means "not analyzed yet". */
class AnalysisStore(context: Context) {
    private val appContext = context.applicationContext
    private val root = File(appContext.filesDir, "recordings")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private fun file(id: String): File = File(File(root, id), "analysis.json")

    fun get(id: String): AnalysisRecord? {
        val file = file(id)
        if (!file.exists()) return null
        return runCatching { json.decodeFromString(AnalysisRecord.serializer(), file.readText()) }.getOrNull()
    }

    fun put(id: String, record: AnalysisRecord) {
        val file = file(id)
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(AnalysisRecord.serializer(), record))
    }

    /** Drops the analysis so the next queue run re-reads the (edited) transcript. */
    fun remove(id: String) {
        file(id).delete()
    }

    /** Forgets failed attempts so the next run tries those recordings again. */
    fun clearFailures() {
        val dir = File(appContext.filesDir, "recordings")
        dir.listFiles()?.forEach { session ->
            val record = get(session.name) ?: return@forEach
            if (record.analysis == null) file(session.name).delete()
        }
    }

    fun recordSuccess(id: String, analysis: Analysis) =
        put(id, AnalysisRecord(analysis = analysis, updatedAt = System.currentTimeMillis()))

    fun recordFailure(id: String, previous: AnalysisRecord?, error: String) =
        put(
            id,
            AnalysisRecord(
                error = error,
                attempts = (previous?.attempts ?: 0) + 1,
                updatedAt = System.currentTimeMillis(),
            ),
        )
}
