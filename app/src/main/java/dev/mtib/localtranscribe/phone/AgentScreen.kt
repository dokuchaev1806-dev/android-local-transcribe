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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.RecordingController
import dev.mtib.localtranscribe.core.agent.AgentEngine
import dev.mtib.localtranscribe.core.agent.AgentMessage
import dev.mtib.localtranscribe.phone.ui.IconBadge
import dev.mtib.localtranscribe.phone.ui.MetaChip
import dev.mtib.localtranscribe.phone.ui.Panel
import dev.mtib.localtranscribe.phone.ui.PulsingDot
import dev.mtib.localtranscribe.phone.ui.formatTimestamp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentScreen(context: Context, onOpenSearch: () -> Unit, onBack: () -> Unit) {
    val messages by AgentEngine.messages.collectAsState()
    val busy by AgentEngine.busy.collectAsState()
    val heard by RecordingController.committed.collectAsState()
    val dayMode by RecordingController.dayMode.collectAsState()
    val recording by RecordingController.isRecording.collectAsState()
    val preparing by RecordingController.isPreparing.collectAsState()
    val listening = dayMode && (recording || preparing)
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(AgentEngine.PUBLIC_NAME, style = MaterialTheme.typography.titleLarge) },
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
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(stringResource(R.string.agent_input)) },
                    maxLines = 3,
                )
                IconButton(
                    onClick = {
                        AgentEngine.ask(context, input)
                        input = ""
                    },
                    enabled = input.isNotBlank() && !busy,
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.agent_send),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Panel(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (listening) {
                        PulsingDot(MaterialTheme.colorScheme.error)
                    } else {
                        IconBadge(
                            icon = Icons.Filled.SupportAgent,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            size = 34,
                        )
                    }
                    Spacer(Modifier.size(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (listening) {
                                stringResource(R.string.agent_listening)
                            } else {
                                stringResource(R.string.agent_off)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = if (listening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (listening && heard.isNotBlank()) {
                                stringResource(R.string.agent_heard, heard.takeLast(60))
                            } else {
                                stringResource(R.string.agent_hint)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.size(8.dp))
                    TextButton(onClick = onOpenSearch) {
                        Text(stringResource(R.string.agent_search))
                    }
                    Button(
                        onClick = {
                            if (listening) {
                                RecordingService.stop(context)
                            } else {
                                RecordingService.start(context, dayMode = true)
                            }
                        },
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Text(
                            stringResource(if (listening) R.string.agent_stop else R.string.agent_start),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (busy) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.size(8.dp))
                    Text(
                        stringResource(R.string.agent_thinking),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { "${it.at}-${it.role}" }) { message ->
                    AgentBubble(message)
                }
            }
        }
    }
}

@Composable
private fun AgentBubble(message: AgentMessage) {
    val fromUser = message.role == "user"
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Panel(
            Modifier.widthIn(max = 300.dp),
            container = if (fromUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            },
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    message.text,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                MetaChip(
                    icon = Icons.Filled.SupportAgent,
                    text = if (fromUser) stringResource(R.string.agent_you) else AgentEngine.PUBLIC_NAME,
                    tint = if (fromUser) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}
