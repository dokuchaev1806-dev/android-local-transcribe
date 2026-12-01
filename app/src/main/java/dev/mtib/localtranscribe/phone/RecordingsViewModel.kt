package dev.mtib.localtranscribe.phone

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.mtib.localtranscribe.core.analysis.Analysis
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.notion.NotionSync
import dev.mtib.localtranscribe.core.session.RecordingRepository
import dev.mtib.localtranscribe.core.session.RecordingSession
import dev.mtib.localtranscribe.core.tasks.TaskEntry
import dev.mtib.localtranscribe.core.tasks.TaskReminders
import dev.mtib.localtranscribe.core.tasks.TaskStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RecordingsViewModel(app: Application) : AndroidViewModel(app) {
    val repository = RecordingRepository(app)
    private val analyses = AnalysisStore(app)
    private val taskStore = TaskStore(app)

    private val _sessions = MutableStateFlow<List<RecordingSession>>(emptyList())
    val sessions = _sessions.asStateFlow()

    private val _audioBytes = MutableStateFlow(0L)
    val audioBytes = _audioBytes.asStateFlow()

    private val _notes = MutableStateFlow<Map<String, Analysis>>(emptyMap())
    val notes = _notes.asStateFlow()

    private val _tasks = MutableStateFlow<List<TaskEntry>>(emptyList())
    val tasks = _tasks.asStateFlow()

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            repository.pruneOldAudio()
            load()
            syncTasks()
        }
    }

    fun refreshTasks() {
        viewModelScope.launch(Dispatchers.IO) { syncTasks() }
    }

    fun setTaskDone(key: String, done: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            taskStore.setDone(key, done)
            _tasks.value = taskStore.all()
            TaskReminders.reschedule(getApplication())
            if (done) NotionSync.markDone(getApplication(), key)
        }
    }

    fun delete(id: String) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.delete(id)
            load()
        }
    }

    fun notesFor(id: String): Analysis? = _notes.value[id]

    private fun syncTasks() {
        taskStore.sync()
        _tasks.value = taskStore.all()
        TaskReminders.reschedule(getApplication())
    }

    private fun load() {
        val sessions = repository.list()
        _sessions.value = sessions
        _audioBytes.value = repository.audioBytes()
        _notes.value = sessions.mapNotNull { session ->
            analyses.get(session.id)?.analysis?.let { session.id to it }
        }.toMap()
    }
}
