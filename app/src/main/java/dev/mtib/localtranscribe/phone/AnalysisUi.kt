package dev.mtib.localtranscribe.phone

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.analysis.Analysis
import dev.mtib.localtranscribe.core.analysis.AnalysisQueue
import dev.mtib.localtranscribe.core.analysis.ApiKeyStore

/** Settings card for the DeepSeek key, plus a one-line status of the analysis queue. */
@Composable
fun AnalysisKeyCard(context: Context, modifier: Modifier = Modifier) {
    var hasKey by remember { mutableStateOf(ApiKeyStore.load(context) != null) }
    var model by remember { mutableStateOf(ApiKeyStore.model(context)) }
    var dialogOpen by remember { mutableStateOf(false) }
    val queueState by AnalysisQueue.state.collectAsState()

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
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
            Spacer(Modifier.size(12.dp))
            TextButton(onClick = { dialogOpen = true }) {
                Text(stringResource(if (hasKey) R.string.action_change else R.string.action_enter_key))
            }
        }
    }

    if (dialogOpen) {
        AnalysisKeyDialog(
            hasKey = hasKey,
            currentModel = model,
            onDismiss = { dialogOpen = false },
            onSave = { key, newModel ->
                ApiKeyStore.save(context, key)
                ApiKeyStore.setModel(context, newModel)
                hasKey = key.isNotBlank()
                model = ApiKeyStore.model(context)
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
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(currentModel) }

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
            }
        },
        confirmButton = {
            TextButton(enabled = key.isNotBlank(), onClick = { onSave(key, model) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            Row {
                if (hasKey) {
                    TextButton(onClick = { onSave("", model) }) {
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
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (analysis.summary.isNotBlank()) {
            AnalysisSectionTitle(stringResource(R.string.analysis_summary))
            Text(analysis.summary, style = MaterialTheme.typography.bodyLarge)
        }
        AnalysisListSection(R.string.analysis_important, analysis.important)
        AnalysisListSection(R.string.analysis_events, analysis.events)
        if (analysis.tasks.isNotEmpty()) {
            AnalysisSectionTitle(stringResource(R.string.analysis_tasks))
            analysis.tasks.forEach { task ->
                val due = task.due?.takeIf { it.isNotBlank() }
                Text(
                    if (due != null) "• ${task.text} — $due" else "• ${task.text}",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        if (analysis.topics.isNotEmpty()) {
            Text(
                stringResource(R.string.analysis_topics, analysis.topics.joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AnalysisSectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun AnalysisListSection(titleRes: Int, items: List<String>) {
    if (items.isEmpty()) return
    AnalysisSectionTitle(stringResource(titleRes))
    items.forEach { item ->
        Text("• $item", style = MaterialTheme.typography.bodyLarge)
    }
}

/** Two-line summary for a recording card. */
@Composable
fun AnalysisSummaryLine(analysis: Analysis, modifier: Modifier = Modifier) {
    Text(
        analysis.summary,
        modifier = modifier,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
}
