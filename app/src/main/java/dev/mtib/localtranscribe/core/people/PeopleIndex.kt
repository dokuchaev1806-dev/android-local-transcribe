package dev.mtib.localtranscribe.core.people

import android.content.Context
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.memory.MemoryEntry
import dev.mtib.localtranscribe.core.memory.MemoryStore
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.session.RecordingSession
import dev.mtib.localtranscribe.core.tasks.TaskEntry
import dev.mtib.localtranscribe.core.tasks.TaskStore

/** Everything the app knows about one person: facts, open tasks and the recordings mentioning them. */
data class PersonView(
    val name: String,
    val facts: List<MemoryEntry>,
    val tasks: List<TaskEntry>,
    val recordings: List<RecordingSession>,
)

/** Reads the memory, tasks and transcripts to build a per-person view; all local, no network. */
class PeopleIndex(context: Context) {
    private val app = context.applicationContext
    private val memory = MemoryStore(app)
    private val analyses = AnalysisStore(app)
    private val tasks = TaskStore(app)
    private val repository = RecordingRepository(app)

    /** Names we have facts about, most recently mentioned first. */
    fun names(): List<String> = memory.entries()
        .filter { !it.who.isNullOrBlank() }
        .groupBy { it.who!! }
        .mapValues { (_, facts) -> facts.maxOf { it.lastSeen } }
        .entries
        .sortedByDescending { it.value }
        .map { it.key }

    /** Forgets a person: their facts, their tasks and, optionally, the recordings mentioning them. */
    fun forget(name: String, deleteRecordings: Boolean): Int {
        var removed = memory.forget(name)
        removed += tasks.forget(name)
        if (deleteRecordings) {
            for (session in view(name).recordings) {
                repository.delete(session.id)
                removed++
            }
        }
        return removed
    }

    fun view(name: String): PersonView {
        val needle = name.lowercase()
        val sessions = repository.list()
        val mentioned = sessions.filter { session ->
            session.transcript.lowercase().contains(needle) ||
                analyses.get(session.id)?.analysis?.facts?.any { it.who?.equals(name, true) == true } == true
        }
        return PersonView(
            name = name,
            facts = memory.entries().filter { it.who?.equals(name, true) == true }.sortedByDescending { it.lastSeen },
            tasks = tasks.all().filter { it.text.lowercase().contains(needle) },
            recordings = mentioned,
        )
    }
}
