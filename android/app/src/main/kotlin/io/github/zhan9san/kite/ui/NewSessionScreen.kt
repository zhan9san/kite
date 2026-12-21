package io.github.zhan9san.kite.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.Screen

/** New chat: pick a project, recent ones first as cards, then ask Claude the first thing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSessionScreen(model: KiteViewModel, path: String) {
    val folders by model.folders.collectAsStateWithLifecycle()
    val root by model.root.collectAsStateWithLifecycle()
    val sessions by model.sessions.collectAsStateWithLifecycle()
    var text by remember(path) { mutableStateOf("") }
    val creating by model.creating.collectAsStateWithLifecycle()
    val listing = folders?.takeIf { it.path == path }
    val connection by model.connection.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val host by model.host.collectAsStateWithLifecycle()
    val name = projectName(path, root)
    val lastUsed = remember(sessions) { sessions.groupBy { it.folder }.mapValues { (_, list) -> list.maxOf { it.updated } } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.new_session)) },
                navigationIcon = { IconButton(onClick = { model.back() }) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) } },
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().imePadding()) {
                Composer(text, { text = it }, stringResource(R.string.new_session_prompt, name), canSend = text.isNotBlank() && !creating) {
                    model.newSession(path, text.trim())
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ConnectionBanner(connection, problem, host?.shownName.orEmpty(), onRetry = { model.retry() })
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                val recent = listing?.recent.orEmpty()
                if (path.isEmpty() && recent.isNotEmpty()) {
                    item { Header(stringResource(R.string.recent)) }
                    items(recent.chunked(2), key = { "recent:" + it.first() }) { pair ->
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            for (folder in pair) {
                                ProjectCard(projectName(folder, root), lastUsed[folder], Modifier.weight(1f)) { model.navigate(Screen.NewSession(folder)) }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    item { Header(stringResource(R.string.browse_folders)) }
                }
                if (path.isNotEmpty()) {
                    item {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            ProjectAvatar(name, size = 48.dp)
                            Column {
                                Text(name, style = MaterialTheme.typography.titleLarge)
                                Text("$root/$path", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (!listing?.dirs.isNullOrEmpty()) item { Header(stringResource(R.string.subfolders)) }
                }
                if (listing == null) {
                    item { Text(stringResource(R.string.loading), modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else if (listing.dirs.isEmpty()) {
                    item { Text(stringResource(R.string.no_folders), modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(listing?.dirs.orEmpty(), key = { it.path }) { dir ->
                    FolderRow(dir.name) { model.navigate(Screen.NewSession(dir.path)) }
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
private fun ProjectCard(name: String, lastUsed: Long?, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ProjectAvatar(name, size = 36.dp)
            Column {
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (lastUsed != null) {
                    Text(ago(lastUsed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun FolderRow(name: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(painterResource(R.drawable.ic_folder), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}
