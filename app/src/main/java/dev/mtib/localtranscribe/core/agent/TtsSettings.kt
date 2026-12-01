package dev.mtib.localtranscribe.core.agent

import android.content.Context

/** Address of the optional synthesis server (a small VITS model on the Mac), empty = system voice. */
object TtsSettings {
    private const val PREFS = "tts"
    private const val KEY_URL = "url"

    fun url(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_URL, "")?.trim().orEmpty()

    fun setUrl(context: Context, url: String) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_URL, url.trim()).apply()
    }
}
