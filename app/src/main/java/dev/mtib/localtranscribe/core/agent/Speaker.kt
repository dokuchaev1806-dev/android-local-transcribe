package dev.mtib.localtranscribe.core.agent

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Reads answers aloud with the system Russian voice; [speaking] is used to ignore our own echo. */
class Speaker(context: Context) {
    private var tts: TextToSpeech? = null
    private var ready = false

    @Volatile
    var speaking: Boolean = false
        private set

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) return@TextToSpeech
            val russian = Locale("ru", "RU")
            if ((tts?.isLanguageAvailable(russian) ?: -1) >= TextToSpeech.LANG_AVAILABLE) {
                tts?.language = russian
            }
            tts?.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        speaking = true
                    }

                    override fun onDone(utteranceId: String?) {
                        speaking = false
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        speaking = false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        speaking = false
                    }
                },
            )
        }
    }

    fun speak(text: String) {
        if (!ready || text.isBlank()) return
        tts?.speak(text.take(MAX_CHARS), TextToSpeech.QUEUE_FLUSH, null, "agent")
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private companion object {
        const val MAX_CHARS = 700
    }
}
