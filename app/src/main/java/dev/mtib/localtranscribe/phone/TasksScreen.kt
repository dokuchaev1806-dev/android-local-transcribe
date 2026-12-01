package dev.mtib.localtranscribe.phone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.tasks.TaskEntry
import dev.mtib.localtranscribe.phone.ui.MetaChip
import dev.mtib.localtranscribe.phone.ui.Panel
import dev.mtib.localtranscribe.phone.ui.formatTimestamp

/** Every promise the recordings produced, with a checkbox that sticks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(vm: RecordingsViewModel, onBack: () -> Unit) {
    LaunchedEffect(Unit) { vm.refreshTasks() }
    val tasks by vm.tasks.collectAsState()

    val open = tasks.filter { !it.done }
    val withDue = open.filter { it.dueAt != null }.sortedBy { it.dueAt }
    val noDue = open.filter { it.dueAt == null }.sortedByDescending { it.createdAt }
    val done = tasks.filter { it.done }.sortedByDescending { it.createdAt }.take(30)
    val now = System.currentTimeMillis()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tasks_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        if (tasks.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    stringResource(R.string.tasks_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (withDue.isNotEmpty()) {
                item(key = "h-due") { TaskSection(stringResource(R.string.tasks_with_due)) }
                items(withDue, key = { it.key }) { task -> TaskRow(task, now) { vm.setTaskDone(task.key, it) } }
            }
            if (noDue.isNotEmpty()) {
                item(key = "h-nodue") { TaskSection(stringResource(R.string.tasks_without_due)) }
                items(noDue, key = { it.key }) { task -> TaskRow(task, now) { vm.setTaskDone(task.key, it) } }
            }
            if (done.isNotEmpty()) {
                item(key = "h-done") { TaskSection(stringResource(R.string.tasks_done)) }
                items(done, key = { it.key }) { task -> TaskRow(task, now) { vm.setTaskDone(task.key, it) } }
            }
        }
    }
}

@Composable
private fun TaskSection(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    )
}

@Composable
private fun TaskRow(task: TaskEntry, now: Long, onDone: (Boolean) -> Unit) {
    val overdue = !task.done && task.dueAt != null && task.dueAt < now
    Panel {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = task.done,
                onCheckedChange = onDone,
                colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
            )
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(
                    task.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (task.done) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textDecoration = if (task.done) TextDecoration.LineThrough else null,
                )
                val dueAt = task.dueAt
                if (dueAt != null) {
                    Spacer(Modifier.height(6.dp))
                    MetaChip(
                        icon = Icons.Filled.Schedule,
                        text = formatTimestamp(dueAt),
                        tint = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
