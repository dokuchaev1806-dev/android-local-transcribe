package dev.mtib.localtranscribe.phone

import android.media.MediaPlayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.RecordingController
import dev.mtib.localtranscribe.core.analysis.Analysis
import dev.mtib.localtranscribe.core.analysis.AnalysisQueue
import dev.mtib.localtranscribe.core.analysis.AnalysisStore
import dev.mtib.localtranscribe.core.export.ShareHelper
import dev.mtib.localtranscribe.core.session.RecordingSession
import dev.mtib.localtranscribe.core.session.SegmentMark
import dev.mtib.localtranscribe.core.tasks.TaskEntry
import dev.mtib.localtranscribe.phone.ui.DayGroup
import dev.mtib.localtranscribe.phone.ui.IconBadge
import dev.mtib.localtranscribe.phone.ui.MetaChip
import dev.mtib.localtranscribe.phone.ui.Panel
import dev.mtib.localtranscribe.phone.ui.PulsingDot
import dev.mtib.localtranscribe.phone.ui.Waveform
import dev.mtib.localtranscribe.phone.ui.formatDayTitle
import dev.mtib.localtranscribe.phone.ui.formatDuration
import dev.mtib.localtranscribe.phone.ui.formatDurationHm
import dev.mtib.localtranscribe.phone.ui.formatDurationHms
import dev.mtib.localtranscribe.phone.ui.formatTimestamp
import dev.mtib.localtranscribe.phone.ui.groupByDay
import dev.mtib.localtranscribe.phone.ui.isToday
import dev.mtib.localtranscribe.phone.ui.isYesterday
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingListScreen(
    vm: RecordingsViewModel,
    onNew: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenActive: () -> Unit,
    onToggleDayMode: (Boolean) -> Unit,
    onOpenTasks: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPeople: () -> Unit,
    onOpenAgent: () -> Unit,
) {
    // Refresh on entry and again the instant a new session is saved (so it appears immediately).
    val lastCompleted by RecordingController.lastCompletedId.collectAsState()
    LaunchedEffect(lastCompleted) { vm.refresh() }
    val lastAnalyzed by AnalysisQueue.lastAnalyzedId.collectAsState()
    LaunchedEffect(lastAnalyzed) { if (lastAnalyzed != null) vm.refresh() }
    val postWorking by dev.mtib.localtranscribe.core.post.TranscriptionQueue.working.collectAsState()
    LaunchedEffect(postWorking) { if (postWorking == null) vm.refresh() }
    val sessions by vm.sessions.collectAsState()
    val notes by vm.notes.collectAsState()
    val tasks by vm.tasks.collectAsState()
    val queueState by AnalysisQueue.state.collectAsState()
    val openTasksCount = tasks.count { !it.done }

    val recording by RecordingController.isRecording.collectAsState()
    val preparing by RecordingController.isPreparing.collectAsState()
    val finalizing by RecordingController.isFinalizing.collectAsState()
    val rollingOver by RecordingController.isRollingOver.collectAsState()
    val dayMode by RecordingController.dayMode.collectAsState()
    val active = recording || preparing || finalizing
    val dayActive = dayMode && (active || rollingOver)
    val elapsed by RecordingController.elapsedMs.collectAsState()
    val committed by RecordingController.committed.collectAsState()
    val pending by RecordingController.pending.collectAsState()
    val audioBytes by vm.audioBytes.collectAsState()

    val groups = remember(sessions) { groupByDay(sessions) }
    val todayMs = remember(sessions) {
        sessions.filter { isToday(it.meta.createdAt) }.sumOf { it.meta.durationMs }
    }
    val nextTask = remember(tasks) {
        tasks.filter { !it.done }.minByOrNull { it.dueAt ?: Long.MAX_VALUE }
    }
    val latestImportant = remember(sessions, notes) {
        sessions.firstNotNullOfOrNull { session -> notes[session.id]?.important?.firstOrNull() }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.weight(1f))
                if (dayActive) {
                    MetaChip(
                        icon = Icons.Filled.AllInclusive,
                        text = stringResource(R.string.day_mode_title),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.size(8.dp))
                }
                IconButton(onClick = onOpenAgent) {
                    Icon(
                        Icons.Filled.SupportAgent,
                        contentDescription = stringResource(R.string.agent_title),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = onOpenPeople) {
                    Icon(
                        Icons.Filled.People,
                        contentDescription = stringResource(R.string.people_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                BadgedBox(
                    badge = {
                        if (openTasksCount > 0) {
                            Badge(containerColor = MaterialTheme.colorScheme.tertiary, contentColor = MaterialTheme.colorScheme.onTertiary) {
                                Text(openTasksCount.toString())
                            }
                        }
                    },
                ) {
                    IconButton(onClick = onOpenTasks) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = stringResource(R.string.tasks_title),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.settings_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        floatingActionButton = {
            if (!active) {
                ExtendedFloatingActionButton(
                    onClick = onNew,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    shape = MaterialTheme.shapes.large,
                    icon = { Icon(Icons.Filled.Mic, contentDescription = null) },
                    text = {
                        Text(
                            stringResource(R.string.action_new_recording),
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            DayModeRow(
                checked = dayActive,
                enabled = dayActive || !active,
                onToggle = onToggleDayMode,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            )
            val running = queueState as? AnalysisQueue.State.Running
            if (running != null) {
                ProcessingPanel(
                    done = running.done,
                    total = running.total,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
                )
            }
            if (sessions.isNotEmpty() && !active) {
                SummaryCard(
                    todayMs = todayMs,
                    openTasks = openTasksCount,
                    nextTask = nextTask,
                    important = latestImportant,
                    onOpenTasks = onOpenTasks,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
                )
            }
            if (!active && sessions.isEmpty()) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    IconBadge(Icons.Filled.Mic, MaterialTheme.colorScheme.primary, size = 88)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        stringResource(R.string.empty_state),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (active) {
                        item(key = "ongoing") {
                            OngoingCard(
                                preparing = preparing,
                                finalizing = finalizing,
                                elapsedMs = elapsed,
                                committed = committed,
                                pending = pending,
                                dayMode = dayActive,
                                onClick = onOpenActive,
                            )
                        }
                    }
                    groups.forEach { group ->
                        item(key = "day-${group.dayStart}") { DayHeader(group) }
                        items(group.sessions, key = { it.id }) { session ->
                            RecordingCard(session, notes[session.id]) { onOpen(session.id) }
                        }
                    }
                    item(key = "storage") {
                        StorageFooter(
                            audioBytes = audioBytes,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessingPanel(done: Int, total: Int, modifier: Modifier = Modifier) {
    Panel(modifier, container = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                stringResource(R.string.processing_title, done, total),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { if (total > 0) done.toFloat() / total else 0f },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
            )
        }
    }
}

@Composable
private fun SummaryCard(
    todayMs: Long,
    openTasks: Int,
    nextTask: TaskEntry?,
    important: String?,
    onOpenTasks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Panel(modifier) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.summary_today),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    formatDurationHm(todayMs),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (openTasks > 0) {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onOpenTasks),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MetaChip(
                        icon = Icons.Filled.CheckCircle,
                        text = stringResource(R.string.summary_tasks, openTasks),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                    val task = nextTask
                    if (task != null) {
                        Spacer(Modifier.size(8.dp))
                        Text(
                            task.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (important != null) {
                Text(
                    stringResource(R.string.summary_important, important),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DayModeRow(
    checked: Boolean,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Panel(modifier, container = if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(
                icon = Icons.Filled.AllInclusive,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(14.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.day_mode_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.day_mode_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(8.dp))
            Switch(checked = checked, onCheckedChange = onToggle, enabled = enabled)
        }
    }
}

@Composable
private fun DayHeader(group: DayGroup) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 3.dp, height = 15.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
        )
        Spacer(Modifier.size(9.dp))
        Text(
            when {
                isToday(group.dayStart) -> stringResource(R.string.day_today)
                isYesterday(group.dayStart) -> stringResource(R.string.day_yesterday)
                else -> formatDayTitle(group.dayStart)
            },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.weight(1f))
        Text(
            formatDurationHm(group.totalMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StorageFooter(audioBytes: Long, modifier: Modifier = Modifier) {
    val size = if (audioBytes >= 1_000_000_000L) {
        stringResource(R.string.size_gb, audioBytes / 1_000_000_000.0)
    } else {
        stringResource(R.string.size_mb, (audioBytes / 1_000_000L).toInt())
    }
    Column(modifier.padding(horizontal = 4.dp)) {
        Text(
            stringResource(R.string.storage_note, size),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.export_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        )
    }
}

@Composable
private fun OngoingCard(
    preparing: Boolean,
    finalizing: Boolean,
    elapsedMs: Long,
    committed: String,
    pending: Boolean,
    dayMode: Boolean,
    onClick: () -> Unit,
) {
    val label = when {
        preparing -> stringResource(R.string.state_loading_model)
        finalizing -> stringResource(R.string.state_finalizing)
        dayMode -> stringResource(R.string.state_recording_day)
        else -> stringResource(R.string.state_recording)
    }
    val dotColor = when {
        preparing || finalizing -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.error
    }
    val base = committed.trim()
    val tail = when {
        base.isNotEmpty() -> base.takeLast(140) + if (pending) " …" else ""
        pending -> stringResource(R.string.state_listening)
        else -> ""
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Box(
            Modifier.background(
                Brush.verticalGradient(
                    listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), Color.Transparent),
                ),
            ),
        ) {
            Column(Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PulsingDot(dotColor)
                    Spacer(Modifier.size(8.dp))
                    Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.weight(1f))
                    if (dayMode) {
                        MetaChip(
                            icon = Icons.Filled.AllInclusive,
                            text = stringResource(R.string.day_mode_title),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (preparing) "…" else formatDuration(elapsedMs),
                    fontSize = 34.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    tail.ifBlank { "…" },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RecordingCard(session: RecordingSession, analysis: Analysis?, onClick: () -> Unit) {
    Panel(Modifier.clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(formatTimestamp(session.meta.createdAt), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                MetaChip(
                    icon = Icons.Filled.Schedule,
                    text = formatDuration(session.meta.durationMs),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(7.dp))
            Text(
                analysis?.summary?.takeIf { it.isNotBlank() }
                    ?: session.transcript.ifBlank { stringResource(R.string.no_speech) },
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val tasks = analysis?.tasks?.size ?: 0
            val people = analysis?.facts?.mapNotNull { it.who }?.filter { it.isNotBlank() }?.distinct().orEmpty()
            if (tasks > 0 || people.isNotEmpty() || session.meta.audioDeleted) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tasks > 0) {
                        MetaChip(
                            icon = Icons.Filled.CheckCircle,
                            text = tasks.toString(),
                            tint = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    if (people.isNotEmpty()) {
                        MetaChip(
                            icon = Icons.Filled.Person,
                            text = people.take(2).joinToString(", "),
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    if (session.meta.audioDeleted) {
                        MetaChip(
                            icon = Icons.Filled.VolumeOff,
                            text = stringResource(R.string.no_audio),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedDots(modifier: Modifier = Modifier) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            step = (step + 1) % 3
        }
    }
    Text(
        ".".repeat(step + 1),
        modifier = modifier,
        fontSize = 22.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
fun ActiveRecordingScreen(onStopped: () -> Unit) {
    val context = LocalContext.current
    val isRecording by RecordingController.isRecording.collectAsState()
    val isPreparing by RecordingController.isPreparing.collectAsState()
    val isFinalizing by RecordingController.isFinalizing.collectAsState()
    val rollingOver by RecordingController.isRollingOver.collectAsState()
    val dayMode by RecordingController.dayMode.collectAsState()
    val todayTotal by RecordingController.todayTotalMs.collectAsState()
    val elapsed by RecordingController.elapsedMs.collectAsState()
    val waveform by RecordingController.waveform.collectAsState()
    val committed by RecordingController.committed.collectAsState()
    val pending by RecordingController.pending.collectAsState()

    // Leave this screen only once the session is fully done (recorded, finalized, and saved),
    // so a stopping session stays visible (as "Finalizing…") instead of vanishing.
    val active = isRecording || isPreparing || isFinalizing || rollingOver
    var wasActive by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active) wasActive = true
        if (wasActive && !active) onStopped()
    }

    val transcriptScroll = rememberScrollState()
    LaunchedEffect(committed) { transcriptScroll.animateScrollTo(transcriptScroll.maxValue) }

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PulsingDot(
                if (isPreparing || isFinalizing) MaterialTheme.colorScheme.tertiary
                else MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.size(8.dp))
            Text(
                when {
                    isPreparing -> stringResource(R.string.state_loading_model)
                    isFinalizing -> stringResource(R.string.state_finalizing)
                    dayMode -> stringResource(R.string.state_recording_day)
                    else -> stringResource(R.string.state_recording)
                },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            if (isPreparing) "…" else formatDuration(elapsed),
            fontSize = 52.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (dayMode) {
            Spacer(Modifier.height(6.dp))
            MetaChip(
                icon = Icons.Filled.AllInclusive,
                text = stringResource(R.string.day_total, formatDurationHms(todayTotal)),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(18.dp))
        Panel {
            Waveform(
                levels = waveform,
                modifier = Modifier.fillMaxWidth().height(96.dp).padding(14.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Panel(Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(transcriptScroll).padding(16.dp),
            ) {
                Text(
                    committed,
                    fontSize = 16.sp,
                    lineHeight = 24.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (pending) {
                    AnimatedDots(modifier = Modifier.padding(top = if (committed.isBlank()) 0.dp else 8.dp))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = { RecordingService.stop(context) },
            enabled = isRecording,
            shape = MaterialTheme.shapes.large,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
            ),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Icon(Icons.Filled.Stop, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.action_stop), fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingDetailScreen(
    id: String,
    vm: RecordingsViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var session by remember { mutableStateOf<RecordingSession?>(null) }
    LaunchedEffect(id) { session = vm.repository.get(id) }

    var analysis by remember { mutableStateOf<Analysis?>(null) }
    var segments by remember { mutableStateOf<List<SegmentMark>>(emptyList()) }
    val lastAnalyzed by AnalysisQueue.lastAnalyzedId.collectAsState()
    LaunchedEffect(id, lastAnalyzed) {
        analysis = withContext(Dispatchers.IO) { AnalysisStore(context).get(id)?.analysis }
        segments = withContext(Dispatchers.IO) { vm.repository.getSegments(id) }
    }

    val player = remember { MediaPlayer() }
    var prepared by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var positionMs by remember { mutableIntStateOf(0) }
    var durationMs by remember { mutableIntStateOf(0) }

    // Prepare the player once the session is loaded so the scrubber has a length up front.
    val audioFile = session?.let { vm.repository.audioFile(it.id) }
    val hasAudio = audioFile?.exists() == true

    LaunchedEffect(session?.id) {
        val current = session ?: return@LaunchedEffect
        val file = vm.repository.audioFile(current.id)
        if (!file.exists()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching {
                player.reset()
                player.setDataSource(file.absolutePath)
                player.prepare()
            }
        }
        player.setOnCompletionListener {
            playing = false
            positionMs = 0
            runCatching { player.seekTo(0) }
        }
        durationMs = runCatching { player.duration }.getOrDefault(0)
            .let { if (it > 0) it else current.meta.durationMs.toInt() }
        prepared = true
    }

    // Advance the scrubber while playing.
    LaunchedEffect(playing) {
        while (playing) {
            positionMs = runCatching { player.currentPosition }.getOrDefault(positionMs)
            delay(200)
        }
    }

    DisposableEffect(Unit) {
        onDispose { runCatching { player.release() } }
    }

    var menuOpen by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    val s = session

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    s?.let { vm.delete(it.id); onBack() }
                }) { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s?.let { formatTimestamp(it.meta.createdAt) } ?: stringResource(R.string.state_recording)) },
                actions = {
                    IconButton(onClick = {
                        if (editing) {
                            editing = false
                        } else {
                            draft = s?.transcript.orEmpty()
                            editing = true
                        }
                    }) {
                        Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.action_edit))
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.action_share))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.share_text)) }, onClick = {
                            menuOpen = false
                            s?.let { context.startActivity(ShareHelper.shareIntent(context, vm.repository, it, ShareHelper.Mode.TEXT)) }
                        })
                        if (hasAudio) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.share_audio)) }, onClick = {
                                menuOpen = false
                                s?.let { context.startActivity(ShareHelper.shareIntent(context, vm.repository, it, ShareHelper.Mode.AUDIO)) }
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.share_audio_text)) }, onClick = {
                                menuOpen = false
                                s?.let { context.startActivity(ShareHelper.shareIntent(context, vm.repository, it, ShareHelper.Mode.BOTH)) }
                            })
                        }
                    }
                    IconButton(onClick = { showDeleteConfirm = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.action_delete))
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            if (s != null) {
                if (!hasAudio) {
                    Panel {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(
                                icon = Icons.Filled.VolumeOff,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.size(12.dp))
                            Text(
                                stringResource(R.string.audio_removed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                val total = durationMs.coerceAtLeast(1)
                if (hasAudio) {
                    Panel {
                        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = {
                                    if (!prepared) return@IconButton
                                    if (playing) {
                                        runCatching { player.pause() }
                                        playing = false
                                    } else {
                                        runCatching { player.start() }
                                        playing = true
                                    }
                                }) {
                                    Icon(
                                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                        contentDescription = stringResource(
                                            if (playing) R.string.action_pause else R.string.action_play,
                                        ),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Slider(
                                    value = positionMs.coerceIn(0, total).toFloat(),
                                    onValueChange = {
                                        positionMs = it.toInt()
                                        runCatching { player.seekTo(positionMs) }
                                    },
                                    valueRange = 0f..total.toFloat(),
                                    enabled = prepared,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatDuration(positionMs.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatDuration(durationMs.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Panel {
                        if (editing) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    stringResource(R.string.edit_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    minLines = 6,
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        vm.repository.updateTranscript(s.id, draft)
                                        AnalysisStore(context).remove(s.id)
                                        analysis = null
                                        session = vm.repository.get(s.id)
                                        editing = false
                                        AnalysisQueue.start(context)
                                    }) { Text(stringResource(R.string.action_save)) }
                                    TextButton(onClick = { editing = false }) {
                                        Text(stringResource(R.string.action_cancel))
                                    }
                                }
                            }
                        } else if (segments.isNotEmpty()) {
                            Column(Modifier.padding(vertical = 8.dp)) {
                                segments.forEach { mark ->
                                    Text(
                                        mark.text,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (!hasAudio) return@clickable
                                                runCatching {
                                                    player.seekTo(mark.startMs.toInt())
                                                    player.start()
                                                    playing = true
                                                }
                                            }
                                            .padding(horizontal = 16.dp, vertical = 6.dp),
                                        fontSize = 16.sp,
                                        lineHeight = 24.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        } else {
                            Text(
                                s.transcript.ifBlank { stringResource(R.string.no_speech) },
                                modifier = Modifier.padding(16.dp),
                                fontSize = 16.sp,
                                lineHeight = 24.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    val notesNow = analysis
                    if (notesNow != null && !notesNow.isEmpty) {
                        Spacer(Modifier.height(12.dp))
                        Panel {
                            AnalysisSections(notesNow, modifier = Modifier.padding(16.dp))
                        }
                    }
                }
            }
        }
    }
}
