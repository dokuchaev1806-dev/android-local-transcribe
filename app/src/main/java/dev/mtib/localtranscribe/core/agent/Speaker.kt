package dev.mtib.localtranscribe.core.agent

import android.content.Context
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Jarvis's voice. With a synthesis server configured (a small VITS/Piper model on the Mac) the phone
 * only plays back WAV it receives; otherwise the system Russian voice is used. [speaking] lets the
 * agent ignore its own words when they come back through the microphone.
 */
class Speaker(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var player: MediaPlayer? = null

    @Volatile
    private var speakingFlag: Boolean = false

    @Volatile
    private var speakingSince: Long = 0L

    /**
     * A voice that never reports "done" — a killed engine, an interrupted utterance — would leave
     * the flag set forever and make Jarvis deaf to his own microphone. The flag therefore expires.
     */
    val speaking: Boolean
        get() = speakingFlag && System.currentTimeMillis() - speakingSince < MAX_SPEAK_MS

    private fun setSpeaking(value: Boolean) {
        speakingFlag = value
        if (value) speakingSince = System.currentTimeMillis()
    }

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (!ttsReady) return@TextToSpeech
            val russian = Locale("ru", "RU")
            if ((tts?.isLanguageAvailable(russian) ?: -1) >= TextToSpeech.LANG_AVAILABLE) {
                tts?.language = russian
            }
            tts?.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        setSpeaking(true)
                    }

                    override fun onDone(utteranceId: String?) {
                        setSpeaking(false)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        setSpeaking(false)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        setSpeaking(false)
                    }
                },
            )
        }
    }

    /** Stops mid-sentence, so being interrupted actually silences him. */
    fun stop() {
        runCatching { tts?.stop() }
        runCatching { player?.release() }
        player = null
        setSpeaking(false)
    }

    fun speak(text: String) {
        val clean = text.trim().take(MAX_CHARS)
        if (clean.isBlank()) return
        val server = TtsSettings.url(context)
        if (server.isBlank()) speakLocal(clean) else speakRemote(clean, server)
    }

    private fun speakLocal(text: String) {
        if (!ttsReady) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "agent")
    }

    private fun speakRemote(text: String, server: String) {
        setSpeaking(true)
        scope.launch {
            val file = runCatching { fetchWav(server, text) }.getOrNull()
            if (file == null) {
                setSpeaking(false)
                speakLocal(text)
                return@launch
            }
            play(file)
        }
    }

    private fun fetchWav(server: String, text: String): File? {
        val url = if (server.endsWith("/tts")) server else server.trimEnd('/') + "/tts"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 5_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        return try {
            val body = "{\"text\":${quote(text)}}"
            connection.outputStream.use { it.write(body.toByteArray()) }
            if (connection.responseCode !in 200..299) return null
            val file = File(context.cacheDir, "tts-${System.currentTimeMillis()}.wav")
            connection.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
            file
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }

    private fun play(file: File) {
        setSpeaking(true)
        player?.release()
        val mp = MediaPlayer()
        player = mp
        runCatching {
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                setSpeaking(false)
                it.release()
                file.delete()
            }
            mp.setOnErrorListener { p, _, _ ->
                setSpeaking(false)
                p.release()
                file.delete()
                true
            }
            mp.prepare()
            mp.start()
        }.onFailure {
            setSpeaking(false)
            mp.release()
            file.delete()
        }
    }

    fun shutdown() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false
        player?.release()
        player = null
    }

    private fun quote(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("")
                else -> if (ch.code >= 0x20) append(ch)
            }
        }
        append('"')
    }

    private companion object {
        const val MAX_CHARS = 700
        const val MAX_SPEAK_MS = 40_000L
    }
}
