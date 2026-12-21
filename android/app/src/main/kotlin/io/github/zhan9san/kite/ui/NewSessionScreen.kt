package io.github.zhan9san.kite.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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

/** Picks a folder under the root, then takes the first message. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewSessionScreen(model: KiteViewModel, path: String) {
    val folders by model.folders.collectAsStateWithLifecycle()
    val root by model.root.collectAsStateWithLifecycle()
    var text by remember(path) { mutableStateOf("") }
    val creating by model.creating.collectAsStateWithLifecycle()
    val listing = folders?.takeIf { it.path == path }
    val shown = if (path.isEmpty()) root else "$root/$path"
    val connection by model.connection.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val host by model.host.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.new_session))
                        Text(shown, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.StartEllipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = { model.back() }) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.navigationBarsPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = { Text(stringResource(R.string.new_session_prompt, path.substringAfterLast('/').ifEmpty { stringResource(R.string.this_folder) })) },
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { model.newSession(path, text.trim()) },
                        enabled = text.isNotBlank() && !creating,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.start_here)) }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ConnectionBanner(connection, problem, host?.shownName.orEmpty(), onRetry = { model.retry() })
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                if (path.isEmpty() && !listing?.recent.isNullOrEmpty()) {
                    item { Header(stringResource(R.string.recent)) }
                    items(listing!!.recent, key = { "recent:$it" }) { folder ->
                        FolderRow(folder.ifEmpty { root }, git = false) { model.navigate(Screen.NewSession(folder)) }
                    }
                    item { Header(stringResource(R.string.all_folders)) }
                }
                if (listing == null) {
                    item { Text(stringResource(R.string.loading), modifier = Modifier.padding(16.dp)) }
                } else if (listing.dirs.isEmpty()) {
                    item { Text(stringResource(R.string.no_folders), modifier = Modifier.padding(16.dp)) }
                }
                items(listing?.dirs.orEmpty(), key = { it.path }) { dir ->
                    FolderRow(dir.name, dir.git) { model.navigate(Screen.NewSession(dir.path)) }
                }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun FolderRow(name: String, git: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (git) Text(stringResource(R.string.git), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}
