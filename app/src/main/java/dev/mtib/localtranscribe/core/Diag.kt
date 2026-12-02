package dev.mtib.localtranscribe.core

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A small rolling log the user can share when something goes wrong: recordings, their sizes and
 * transcript lengths, analyses, Jarvis wake-ups. Kept in cache/shared so FileProvider can share it.
 */
object Diag {
    private const val TAG = "LocalTranscribe"
    private const val MAX_BYTES = 200_000L

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        val dir = File(context.applicationContext.cacheDir, "shared").apply { mkdirs() }
        logFile = File(dir, "diag.log")
    }

    @Synchronized
    fun log(event: String, detail: String = "") {
        val line = "${stamp()} $event $detail"
        Log.d(TAG, line)
        val file = logFile ?: return
        runCatching {
            if (file.length() > MAX_BYTES) file.writeText("")
            file.appendText(line.take(600) + "\n")
        }
    }

    fun shareFile(): File? = logFile?.takeIf { it.exists() }

    /** Whole log as text, for the copy published next to the exported notes. */
    fun text(): String = logFile?.let { runCatching { it.readText() }.getOrNull() }.orEmpty()

    private fun stamp(): String = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
}
