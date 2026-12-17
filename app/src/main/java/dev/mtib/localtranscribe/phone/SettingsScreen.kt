package dev.mtib.localtranscribe.phone

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.mtib.localtranscribe.BuildConfig
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.Diag
import dev.mtib.localtranscribe.core.analysis.AnalysisQueue
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.agent.BacklogStore
import dev.mtib.localtranscribe.core.agent.TtsSettings
import dev.mtib.localtranscribe.core.notion.NotionKeyStore
import dev.mtib.localtranscribe.core.notion.NotionSync
import dev.mtib.localtranscribe.phone.ui.IconBadge
import dev.mtib.localtranscribe.phone.ui.Panel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(context: Context, onBack: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnalysisKeyCard(context)
            VoiceCard(context)
            NotionCard(context)
            DiagnosticsCard(context)
            Panel {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.settings_about, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        stringResource(R.string.export_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.settings_backlog, BacklogStore(context).openCount()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.settings_tips),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsCard(context: Context) {
    val file = Diag.shareFile()
    val scope = rememberCoroutineScope()
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    Panel {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon = Icons.Filled.BugReport, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.diag_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (file == null || file.length() == 0L) {
                        stringResource(R.string.diag_empty)
                    } else {
                        stringResource(R.string.diag_size, file.length() / 1024)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = {
                AnalysisStore(context).clearFailures()
                AnalysisQueue.start(context)
            }) { Text(stringResource(R.string.diag_run_all)) }
            TextButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    testResult = null
                    scope.launch {
                        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            dev.mtib.localtranscribe.core.asr.EngineSelfTest.run(context.applicationContext)
                        }
                        testResult = "Parakeet: ${result.parakeet}\nVosk: ${result.vosk}\nWhisper: ${result.whisper}\nГолос: ${result.speaker}\n(${result.sampledSeconds} с аудио)"
                        testing = false
                    }
                },
            ) { Text(if (testing) stringResource(R.string.diag_test_running) else stringResource(R.string.diag_engine_test)) }
            TextButton(
                enabled = !testing,
                onClick = {
                    testResult = null
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            dev.mtib.localtranscribe.core.export.DownloadPublisher.write(
                                context.applicationContext,
                                "проверка-экспорта.txt",
                                "text/plain",
                                "Проверка записи в Документы ${System.currentTimeMillis()}\n",
                            )
                        }
                        testResult = if (ok) "Экспорт: записано ✓" else "Экспорт: ошибка записи"
                    }
                },
            ) { Text("Проверить экспорт") }
            TextButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    testResult = "Скажите «Джарвис, проверка» — слушаю 20 секунд…"
                    scope.launch {
                        val started = System.currentTimeMillis()
                        val heard = kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                            dev.mtib.localtranscribe.core.agent.AgentEngine.lastWake.first { it > started }
                        }
                        testResult = if (heard != null) "Джарвис: услышал ✓" else "Джарвис: не услышал за 20 с"
                        testing = false
                    }
                },
            ) { Text("Проверить Джарвиса") }
            testResult?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (file != null) {
                TextButton(onClick = {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context, context.packageName + ".fileprovider", file,
                    )
                    val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_STREAM, uri)
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(android.content.Intent.createChooser(intent, context.getString(R.string.diag_title)))
                }) { Text(stringResource(R.string.diag_share)) }
            }
        }
    }
}

@Composable
private fun VoiceCard(context: Context) {
    var url by remember { mutableStateOf(TtsSettings.url(context)) }
    var open by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }

    Panel {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon = Icons.Filled.RecordVoiceOver, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.voice_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (url.isBlank()) {
                        stringResource(R.string.voice_system)
                    } else {
                        stringResource(R.string.voice_server, url)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
            TextButton(onClick = {
                draft = url
                open = true
            }) { Text(stringResource(if (url.isBlank()) R.string.action_connect else R.string.action_change)) }
        }
    }

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(stringResource(R.string.voice_title)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.voice_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it.trim() },
                        label = { Text(stringResource(R.string.voice_field)) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    TtsSettings.setUrl(context, draft)
                    url = TtsSettings.url(context)
                    open = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun NotionCard(context: Context) {
    var configured by remember { mutableStateOf(NotionKeyStore.isConfigured(context)) }
    var dialogOpen by remember { mutableStateOf(false) }
    val syncState by NotionSync.state.collectAsState()
    val scope = rememberCoroutineScope()

    Panel(
        container = if (configured) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon = Icons.Filled.Book, tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.notion_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when (val state = syncState) {
                        is NotionSync.Result.Pushed ->
                            if (state.pages == 0) {
                                stringResource(R.string.notion_up_to_date)
                            } else {
                                stringResource(R.string.notion_pushed, state.pages, state.blocks)
                            }
                        is NotionSync.Result.Failed -> state.message
                        NotionSync.Result.NotConfigured ->
                            if (configured) {
                                stringResource(R.string.notion_ready)
                            } else {
                                stringResource(R.string.notion_missing)
                            }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
            TextButton(onClick = { dialogOpen = true }) {
                Text(stringResource(if (configured) R.string.action_change else R.string.action_connect))
            }
        }
    }

    if (dialogOpen) {
        NotionDialog(
            context = context,
            configured = configured,
            onDismiss = { dialogOpen = false },
            onSave = { token, parent ->
                NotionKeyStore.saveToken(context, token)
                NotionKeyStore.setParentPage(context, parent)
                configured = NotionKeyStore.isConfigured(context)
                dialogOpen = false
                if (configured) {
                    scope.launch(Dispatchers.IO) { NotionSync.push(context.applicationContext) }
                }
            },
        )
    }
}

@Composable
private fun NotionDialog(
    context: Context,
    configured: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
) {
    var token by remember { mutableStateOf("") }
    var parent by remember { mutableStateOf(NotionKeyStore.parentPage(context)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.notion_dialog_title)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.notion_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim() },
                    label = { Text(stringResource(R.string.notion_token_field)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = parent,
                    onValueChange = { parent = it.trim() },
                    label = { Text(stringResource(R.string.notion_parent_field)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = token.isNotBlank() && parent.isNotBlank(),
                onClick = { onSave(token, parent) },
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            Row {
                if (configured) {
                    TextButton(onClick = {
                        NotionKeyStore.saveToken(context, "")
                        NotionKeyStore.setParentPage(context, "")
                        onSave("", "")
                    }) { Text(stringResource(R.string.action_disconnect)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}
