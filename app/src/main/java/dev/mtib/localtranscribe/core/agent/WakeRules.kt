package dev.mtib.localtranscribe.core.agent

/**
 * Pure rules of the voice dialogue: where his name is, what is his own echo, what cuts him off.
 * Kept free of Android so they can be tested on the JVM — they used to be the source of the worst
 * bugs ("he doesn't hear me").
 */
object WakeRules {
    private const val MIN_NAME_LENGTH = 5
    private const val LEVENSHTEIN_FROM = 6
    private const val LEVENSHTEIN_TO = 9
    private const val ECHO_SHARE = 0.6

    private val WORD = Regex("\\p{L}+")
    private val WAKE_PATTERN = Regex(
        "(?<!\\p{L})(?:(?:эй|хей|окей|ок|привет)[\\s,]*)?(?:джарвис|джарвиз|джарвисс|джервис|жарвис|жарвиз|jarvis)(?!\\p{L})",
    )
    private val INTERRUPT = Regex(
        "(?<!\\p{L})(стоп|хватит|подожди|погоди|замолчи|тихо|отмена|отмени|не\\s+надо|enough|stop|wait)(?!\\p{L})",
    )
    val STOP_WORDS = setOf(
        "и", "а", "но", "да", "нет", "не", "что", "как", "это", "так", "то", "же", "ли", "бы",
        "в", "во", "на", "с", "со", "к", "по", "у", "о", "об", "от", "до", "за", "из", "для",
        "я", "ты", "вы", "мы", "он", "она", "они", "мне", "меня", "тебя", "вас", "нас", "его",
        "её", "их", "мой", "твой", "ваш", "наш", "там", "тут", "здесь", "сейчас", "уже", "ещё",
        "ну", "вот", "просто", "очень", "вообще", "типа", "короче", "ок", "окей", "ладно",
    )

    /**
     * Where his name is in [text], searching from [from]; null if it is not there. The recognisers
     * spell «Джарвис» however the audio suggests — "джазость", "бежарьтесь", "жарьтесь" are real
     * transcripts — so a word that carries the core of the name counts too. A false wake costs a
     * short answer; a name that never answers costs the whole assistant.
     */
    fun findName(text: String, from: Int = 0): IntRange? {
        if (from < 0 || from > text.length) return null
        WAKE_PATTERN.find(text, from)?.let { return it.range }
        for (match in WORD.findAll(text.substring(from))) {
            val word = match.value.lowercase()
            if (word.length < MIN_NAME_LENGTH) continue
            val range = (match.range.first + from)..(match.range.last + from)
            val looksLikeName = word.contains("арви") || word.contains("jarvi") ||
                word.startsWith("джарв") || word.startsWith("джерви") || word.startsWith("жарв") ||
                (word.length in LEVENSHTEIN_FROM..LEVENSHTEIN_TO && levenshtein(word, "джарвис") <= 2)
            if (looksLikeName) return range
        }
        return null
    }

    /** True if the phrase asks him to stop talking right now. */
    fun hasInterrupt(text: String): Boolean = INTERRUPT.containsMatchIn(text.lowercase())

    /** True when what was just heard is his own voice coming back through the microphone. */
    fun isEcho(heard: String, spoken: String): Boolean {
        if (spoken.isBlank()) return false
        if (hasInterrupt(heard)) return false
        val all = WORD.findAll(heard).map { it.value.lowercase() }.toList()
        if (all.isEmpty()) return true
        val mine = WORD.findAll(spoken).map { it.value.lowercase() }.toSet()
        val content = all.filter { it !in STOP_WORDS }
        if (content.size < 2) return all.all { it in mine }
        return content.count { it in mine }.toDouble() / content.size >= ECHO_SHARE
    }

    fun levenshtein(a: String, b: String): Int {
        val row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var previous = row[0]
            row[0] = i
            for (j in 1..b.length) {
                val keep = row[j]
                row[j] = minOf(row[j] + 1, row[j - 1] + 1, previous + if (a[i - 1] == b[j - 1]) 0 else 1)
                previous = keep
            }
        }
        return row[b.length]
    }
}
