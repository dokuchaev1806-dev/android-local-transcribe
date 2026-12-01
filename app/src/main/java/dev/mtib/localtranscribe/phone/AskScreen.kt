package dev.mtib.localtranscribe.phone

import android.content.Context
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mtib.localtranscribe.R
import dev.mtib.localtranscribe.core.analysis.ApiKeyStore
import dev.mtib.localtranscribe.core.analysis.DeepSeekClient
import dev.mtib.localtranscribe.core.search.SearchHit
import dev.mtib.localtranscribe.core.search.SearchIndex
import dev.mtib.localtranscribe.phone.ui.IconBadge
import dev.mtib.localtranscribe.phone.ui.Panel
import dev.mtib.localtranscribe.phone.ui.formatTimestamp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ask a question in words: local search finds the chunks, DeepSeek answers with citations. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskScreen(
    context: Context,
    onOpen: (String) -> Unit,
    onBack: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var answer by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var hits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val hasKey = remember { ApiKeyStore.load(context) != null || !ApiKeyStore.isDefaultServer(context) }

    fun submit() {
        val question = query.trim()
        if (question.length < 2 || busy) return
        busy = true
        error = null
        answer = null
        searched = true
        scope.launch {
            val index = SearchIndex(context)
            val found = withContext(Dispatchers.IO) { index.search(question, limit = 8) }
            hits = found
            val key = ApiKeyStore.load(context).orEmpty()
            if (found.isEmpty() || (key.isBlank() && ApiKeyStore.isDefaultServer(context))) {
                busy = false
                return@launch
            }
            val model = ApiKeyStore.model(context)
            val fragments = found.map { hit ->
                "${formatTimestamp(hit.session.meta.createdAt)}: ${hit.session.transcript.trim()}"
            }
            runCatching {
                withContext(Dispatchers.IO) { DeepSeekClient.ask(key, model, question, fragments, ApiKeyStore.endpoint(context)) }
            }.onSuccess { answer = it }.onFailure { error = it.message ?: "Ошибка" }
            busy = false
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ask_title), style = MaterialTheme.typography.titleLarge) },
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ask_hint)) },
                singleLine = false,
                maxLines = 3,
            )
            Button(
                onClick = { submit() },
                enabled = !busy && query.isNotBlank(),
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.ask_action), fontWeight = FontWeight.SemiBold)
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    stringResource(R.string.ask_thinking),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!hasKey) {
                Text(
                    stringResource(R.string.ask_no_key),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val failure = error
            if (failure != null) {
                Text(
                    stringResource(R.string.ask_error, failure),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val text = answer
            if (text != null) {
                Panel {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(icon = Icons.Filled.Search, tint = MaterialTheme.colorScheme.primary, size = 26)
                            Spacer(Modifier.size(8.dp))
                            Text(
                                stringResource(R.string.ask_answer),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            Text(
                                text,
                                fontSize = 16.sp,
                                lineHeight = 24.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            if (searched && hits.isEmpty() && !busy) {
                Text(
                    stringResource(R.string.ask_no_hits),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (hits.isNotEmpty()) {
                Text(
                    stringResource(R.string.ask_sources),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                val index = remember(hits, query) { SearchIndex(context) }
                hits.forEach { hit ->
                    Panel(Modifier.clickable { onOpen(hit.session.id) }) {
                        Column(Modifier.padding(14.dp)) {
                            Text(
                                formatTimestamp(hit.session.meta.createdAt),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                hit.analysis?.summary?.takeIf { it.isNotBlank() }
                                    ?: index.excerpt(hit.session, query),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                            )
                        }
                    }
                }
            }
        }
    }
}
