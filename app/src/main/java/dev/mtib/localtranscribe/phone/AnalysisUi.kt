package dev.mtib.localtranscribe.phone

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.analysis.Analysis
import dev.mtib.localtranscribe.core.analysis.AnalysisQueue
import dev.mtib.localtranscribe.core.analysis.ApiKeyStore
import dev.mtib.localtranscribe.phone.ui.IconBadge
import dev.mtib.localtranscribe.phone.ui.Panel

/** Settings card for the DeepSeek key, plus a one-line status of the analysis queue. */
@Composable
fun AnalysisKeyCard(context: Context, modifier: Modifier = Modifier) {
    var hasKey by remember {
        mutableStateOf(ApiKeyStore.load(context) != null || !ApiKeyStore.isDefaultServer(context))
    }
    var model by remember { mutableStateOf(ApiKeyStore.model(context)) }
    var server by remember { mutableStateOf(ApiKeyStore.baseUrl(context)) }
    var dialogOpen by remember { mutableStateOf(false) }
    val queueState by AnalysisQueue.state.collectAsState()

    Panel(
        modifier,
        container = if (hasKey) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.error.copy(alpha = 0.10f)
        },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon = Icons.Filled.AutoAwesome, tint = MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.analysis_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when (val state = queueState) {
                        is AnalysisQueue.State.Running ->
                            stringResource(R.string.analysis_running, state.done, state.total)
                        is AnalysisQueue.State.Failed -> state.message
                        else -> if (hasKey) {
                            stringResource(R.string.analysis_key_set, model)
                        } else {
                            stringResource(R.string.analysis_key_missing)
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
            TextButton(onClick = { dialogOpen = true }) {
                Text(stringResource(if (hasKey) R.string.action_change else R.string.action_enter_key))
            }
        }
    }

    if (dialogOpen) {
        AnalysisKeyDialog(
            hasKey = hasKey,
            currentModel = model,
            currentServer = server,
            onDismiss = { dialogOpen = false },
            onSave = { key, newModel, newServer ->
                ApiKeyStore.save(context, key)
                ApiKeyStore.setModel(context, newModel)
                ApiKeyStore.setBaseUrl(context, newServer)
                model = ApiKeyStore.model(context)
                server = ApiKeyStore.baseUrl(context)
                hasKey = ApiKeyStore.load(context) != null || !ApiKeyStore.isDefaultServer(context)
                dialogOpen = false
                AnalysisQueue.start(context)
            },
        )
    }
}

@Composable
private fun AnalysisKeyDialog(
    hasKey: Boolean,
    currentModel: String,
    currentServer: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit,
) {
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(currentModel) }
    var server by remember { mutableStateOf(currentServer) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.analysis_key_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.analysis_key_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim() },
                    label = { Text(stringResource(R.string.analysis_key_field)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it.trim() },
                    label = { Text(stringResource(R.string.analysis_model_field)) },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it.trim() },
                    label = { Text(stringResource(R.string.analysis_server_field)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = key.isNotBlank() || server.trim().trimEnd('/') != ApiKeyStore.DEFAULT_BASE_URL,
                onClick = { onSave(key, model, server) },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Row {
                if (hasKey) {
                    TextButton(onClick = { onSave("", model, server) }) {
                        Text(stringResource(R.string.action_remove_key))
                    }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

/** The notes DeepSeek made of a recording: summary first, then the lists it found. */
@Composable
fun AnalysisSections(analysis: Analysis, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (analysis.summary.isNotBlank()) {
            AnalysisSection(Icons.Filled.AutoAwesome, stringResource(R.string.analysis_summary), MaterialTheme.colorScheme.secondary) {
                Text(analysis.summary, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (analysis.important.isNotEmpty()) {
            AnalysisSection(Icons.Filled.Star, stringResource(R.string.analysis_important), MaterialTheme.colorScheme.tertiary) {
                analysis.important.forEach { BulletLine(it) }
            }
        }
        if (analysis.events.isNotEmpty()) {
            AnalysisSection(Icons.Filled.Event, stringResource(R.string.analysis_events), MaterialTheme.colorScheme.primary) {
                analysis.events.forEach { BulletLine(it) }
            }
        }
        if (analysis.tasks.isNotEmpty()) {
            AnalysisSection(Icons.Filled.CheckCircle, stringResource(R.string.analysis_tasks), MaterialTheme.colorScheme.primary) {
                analysis.tasks.forEach { task ->
                    val due = task.due?.takeIf { it.isNotBlank() }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(16.dp).padding(top = 2.dp),
                        )
                        Text(
                            if (due != null) "${task.text} · $due" else task.text,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
        val people = analysis.facts.mapNotNull { it.who }.filter { it.isNotBlank() }.distinct()
        if (people.isNotEmpty()) {
            AnalysisSection(Icons.Filled.People, stringResource(R.string.analysis_people), MaterialTheme.colorScheme.secondary) {
                Text(people.joinToString(", "), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (analysis.topics.isNotEmpty()) {
            Text(
                stringResource(R.string.analysis_topics, analysis.topics.joinToString(" · ")),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AnalysisSection(
    icon: ImageVector,
    title: String,
    tint: Color,
    content: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconBadge(icon = icon, tint = tint, size = 26)
            Text(title, style = MaterialTheme.typography.titleSmall, color = tint)
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.padding(start = 34.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            content()
        }
    }
}

@Composable
private fun BulletLine(text: String) {
    Text("• $text", style = MaterialTheme.typography.bodyLarge)
}
