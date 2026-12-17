package dev.mtib.localtranscribe.core.asr

/**
 * How two recognitions of the same phrase are compared and cleaned. Pure, so the rules that decide
 * which engine is believed can be tested without models.
 */
object AsrTextRules {
    private val NON_LETTER = Regex("[^\\p{L}]+")

    /** Short Latin words that are normal in Russian speech. */
    private val LATIN_KEEP = setOf("ok", "no", "tv", "up", "ai", "it", "usb", "hd")

    /**
     * Parakeet is multilingual and drifts into English on noisy Russian speech; Vosk is Russian-only.
     * When the primary answer has Latin and the alternative has less, the alternative wins provided
     * it heard a comparable amount of speech.
     */
    fun pickText(primary: String, alternative: String): String {
        if (primary.isBlank()) return alternative
        if (alternative.isBlank()) return cleanup(primary)
        val primaryLatin = latinShare(primary)
        val alternativeLatin = latinShare(alternative)
        val chosen = when {
            // Parakeet stayed in Russian — nothing to fix.
            primaryLatin == 0.0 -> primary
            // Vosk is Russian by design: even one English word Parakeet invented is a reason to switch,
            // as long as Vosk heard a comparable amount of speech instead of dropping the phrase.
            alternativeLatin < primaryLatin && wordCount(alternative) * 2 >= wordCount(primary) -> alternative
            else -> primary
        }
        return cleanup(chosen)
    }

    /** Drops stray one- and two-letter Latin fragments ("Mm", "Th") Parakeet leaves on noise. */
    fun cleanup(text: String): String {
        val words = text.split(' ')
        val kept = words.filter { word ->
            val trimmed = word.trim('.', ',', '!', '?', '-', '…', ' ')
            trimmed.length > 2 || !trimmed.all { it.code < 128 } || trimmed.lowercase() in LATIN_KEEP
        }
        return kept.joinToString(" ")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("\\s+([.,!?…])")) { it.groupValues[1] }
            .trim()
    }

    fun wordCount(text: String): Int = text.split(NON_LETTER).count { it.length > 1 }

    fun latinShare(text: String): Double {
        val words = text.split(NON_LETTER).filter { it.length > 1 }
        if (words.isEmpty()) return 0.0
        return words.count { word -> word.all { it.code < 128 } }.toDouble() / words.size
    }
}
