package dev.mtib.localtranscribe.core.export

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore

/**
 * Writes files into the phone's shared storage without any permission (MediaStore, Android 10+).
 *
 * The app publishes into `Documents/Запись` — a folder the launcher exposes to Linux, so the
 * assistant can read what the app knows. If Documents is not writable through MediaStore on this
 * device, it falls back to `Download/Запись` so nothing is lost: the app keeps working either way.
 */
object DownloadPublisher {
    const val PRIMARY_FOLDER = "Documents/Запись"
    const val FALLBACK_FOLDER = "Download/Запись"
    const val FOLDER = PRIMARY_FOLDER

    private var usingFallback = false

    private const val RELATIVE_DIR = "$PRIMARY_FOLDER/"
    private const val FALLBACK_DIR = "$FALLBACK_FOLDER/"

    /** Creates or overwrites [name] with [content]. */
    fun write(context: Context, name: String, mime: String, content: String, folder: String = RELATIVE_DIR): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val target = resolveFolder(context, folder)
        val uri = findOrCreate(context, target, name, mime) ?: return false
        return runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray()) }
        }.getOrNull() != null
    }

    /** Appends [line] to [name] without touching what is already there. */
    fun appendLine(
        context: Context,
        name: String,
        line: String,
        mime: String = "text/markdown",
        folder: String = RELATIVE_DIR,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val target = resolveFolder(context, folder)
        val uri = findOrCreate(context, target, name, mime) ?: return false
        return runCatching {
            context.contentResolver.openOutputStream(uri, "wa")?.use { it.write((line.trimEnd() + "\n").toByteArray()) }
        }.getOrNull() != null
    }

    /** Where files actually land right now, for the settings screen. */
    fun currentFolder(): String = if (usingFallback) FALLBACK_FOLDER else PRIMARY_FOLDER

    private fun resolveFolder(context: Context, folder: String): String =
        if (usingFallback) fallbackFor(folder) else folder

    /** "Documents/Запись/обзоры/" -> "Download/Запись/обзоры/". */
    private fun fallbackFor(folder: String): String =
        if (folder.startsWith(PRIMARY_DIR)) FALLBACK_DIR + folder.removePrefix(PRIMARY_DIR) else FALLBACK_DIR

    private fun findOrCreate(context: Context, relativeDir: String, name: String, mime: String): Uri? {
        val candidates = if (relativeDir.startsWith("Documents")) {
            listOf(
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            )
        } else {
            listOf(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
        }
        for (collection in candidates) {
            val uri = runCatching { findOrCreateIn(context, collection, relativeDir, name, mime) }.getOrNull()
            if (uri != null) return uri
        }
        if (!usingFallback && relativeDir.startsWith("Documents")) {
            usingFallback = true
            val fallback = fallbackFor(relativeDir)
            return runCatching {
                findOrCreateIn(context, MediaStore.Downloads.EXTERNAL_CONTENT_URI, fallback, name, mime)
            }.getOrNull()
        }
        return null
    }

    private fun findOrCreateIn(context: Context, collection: Uri, relativeDir: String, name: String, mime: String): Uri? {
        val resolver = context.contentResolver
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

    private const val PRIMARY_DIR = "Documents/Запись"
}
