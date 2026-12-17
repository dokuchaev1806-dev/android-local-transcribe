package dev.mtib.localtranscribe.core.tasks

/**
 * Pure rules of the task ledger: the normalized key, matching a spoken completion to a task and
 * merging new tasks without duplicates. Kept free of Android so the rules can be tested in CI.
 */
object TaskRules {
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    const val MIN_TEXT = 4
    const val MIN_MATCH = 6
    const val MAX_KEY_CHARS = 140

    /** "Позвонить Шикостянычу!" and "позвонить шикостянычу" share one key. */
    fun key(text: String): String = text.lowercase()
        .replace(NON_WORD, " ")
        .trim()
        .take(MAX_KEY_CHARS)

    /** Whether saying [phrase] (already keyed) closes [taskKey]; both must be long enough. */
    fun matches(taskKey: String, phrase: String): Boolean {
        val needle = key(phrase)
        if (needle.length < MIN_MATCH) return false
        return taskKey.length >= MIN_MATCH &&
            (taskKey == needle || taskKey.contains(needle) || needle.contains(taskKey))
    }

    /** Marks the first matching open task per phrase done; returns new list and changed keys. */
    fun applyCompletions(
        items: List<TaskEntry>,
        completed: List<String>,
    ): Pair<List<TaskEntry>, List<String>> {
        if (completed.isEmpty()) return items to emptyList()
        val copy = items.toMutableList()
        val changed = mutableListOf<String>()
        for (phrase in completed) {
            val position = copy.indexOfFirst { !it.done && matches(it.key, phrase) }
            if (position >= 0) {
                copy[position] = copy[position].copy(done = true)
                changed += copy[position].key
            }
        }
        return copy to changed
    }

    /** Drops tasks whose text contains [needle] (case-insensitive); blank needle removes nothing. */
    fun forget(items: List<TaskEntry>, needle: String): List<TaskEntry> {
        val text = needle.trim().lowercase()
        if (text.isBlank()) return items
        return items.filterNot { it.text.lowercase().contains(text) }
    }

    /** Tasks in [incoming] whose key is not yet in [current] (same key = same task). */
    fun fresh(current: List<TaskEntry>, incoming: List<TaskEntry>): List<TaskEntry> {
        val keys = current.map { it.key }.toMutableSet()
        val out = mutableListOf<TaskEntry>()
        for (task in incoming) {
            if (keys.add(task.key)) out += task
        }
        return out
    }
}
