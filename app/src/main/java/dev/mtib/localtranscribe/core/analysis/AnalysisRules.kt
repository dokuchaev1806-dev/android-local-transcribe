package dev.mtib.localtranscribe.core.analysis

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Reading what the model sent back. Its answers arrive wrapped in prose, in code fences, or cut
 * off by the token limit; these rules turn such text into an [Analysis] or into merged lines.
 * Kept free of Android so the rules can be tested in CI.
 */
object AnalysisRules {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Serializable
    data class LinesResponse(val lines: List<String> = emptyList())

    fun stripFences(content: String): String {
        val text = content.trim()
        if (!text.startsWith("```")) return text
        return text.removePrefix("```json").removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    /**
     * The model sometimes wraps JSON in prose or gets cut off by the token limit. Take the object
     * between the first "{" and the last "}", and when even that is broken, close the open brackets.
     */
    fun parseAnalysis(content: String): Analysis? {
        val text = stripFences(content)
        val start = text.indexOf('{')
        if (start < 0) return null
        val end = text.lastIndexOf('}')
        val candidates = buildList {
            if (end > start) add(text.substring(start, end + 1))
            add(text.substring(start))
            add(balanceJson(text.substring(start)))
        }
        for (candidate in candidates) {
            runCatching { json.decodeFromString(Analysis.serializer(), candidate) }.getOrNull()?.let { return it }
        }
        return null
    }

    /** Drops the half-written tail and closes whatever brackets are still open. */
    fun balanceJson(text: String): String {
        val out = StringBuilder()
        var depth = 0
        var inString = false
        var escaped = false
        var lastSafe = 0
        for (ch in text) {
            if (inString) {
                out.append(ch)
                when {
                    escaped -> escaped = false
                    ch == '\\' -> escaped = true
                    ch == '"' -> inString = false
                }
                continue
            }
            when (ch) {
                '"' -> { inString = true; out.append(ch) }
                '{', '[' -> { depth++; out.append(ch) }
                '}', ']' -> {
                    depth--
                    out.append(ch)
                    if (depth == 0) lastSafe = out.length
                }
                ',' -> out.append(ch)
                else -> out.append(ch)
            }
            if (depth == 1 && ch == ',') lastSafe = out.length - 1
        }
        val head = if (lastSafe > 0) out.substring(0, lastSafe) else out.toString()
        val trimmed = head.trimEnd().trimEnd(',')
        val closers = ArrayDeque<Char>()
        var str = false
        var esc = false
        for (ch in trimmed) {
            if (str) {
                when {
                    esc -> esc = false
                    ch == '\\' -> esc = true
                    ch == '"' -> str = false
                }
                continue
            }
            when (ch) {
                '"' -> str = true
                '{' -> closers.addLast('}')
                '[' -> closers.addLast(']')
                '}', ']' -> closers.removeLastOrNull()
            }
        }
        val open = StringBuilder()
        if (str) open.append('"')
        while (closers.isNotEmpty()) open.append(closers.removeLast())
        return trimmed + open
    }

    fun parseLines(content: String): List<String>? {
        val text = stripFences(content)
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            json.decodeFromString(LinesResponse.serializer(), text.substring(start, end + 1))
        }.getOrNull()?.lines
    }
}
