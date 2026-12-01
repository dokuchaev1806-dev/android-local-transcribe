package dev.mtib.localtranscribe.core.export

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/**
 * Writes files under Download/ without any storage permission (MediaStore, Android 10+). Used for
 * the markdown the app publishes and for the append-only journals, which several writers share:
 * the app appends its own lines, the assistant appends its notes, and neither rewrites the other.
 */
object DownloadPublisher {
    const val FOLDER = "Download/Запись"
    private const val RELATIVE_DIR = "$FOLDER/"

    /** Creates or overwrites [name] with [content]. Returns false on Android < 10 or on failure. */
    fun write(context: Context, name: String, mime: String, content: String, folder: String = RELATIVE_DIR): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val uri = findOrCreate(context, folder, name, mime) ?: return false
        return context.contentResolver.openOutputStream(uri, "wt")
            ?.use { it.write(content.toByteArray()) } != null
    }

    /** Appends [line] (with a newline) to [name] without touching what is already there. */
    fun appendLine(context: Context, name: String, line: String, mime: String = "text/markdown", folder: String = RELATIVE_DIR): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val uri = findOrCreate(context, folder, name, mime) ?: return false
        return context.contentResolver.openOutputStream(uri, "wa")
            ?.use { it.write((line.trimEnd() + "\n").toByteArray()) } != null
    }

    private fun findOrCreate(context: Context, relativeDir: String, name: String, mime: String): Uri? {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?"
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val existing = resolver.query(collection, projection, selection, arrayOf(name, relativeDir), null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)) else null
            }
        if (existing != null) return existing
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
        }
        return resolver.insert(collection, values)
    }
}
