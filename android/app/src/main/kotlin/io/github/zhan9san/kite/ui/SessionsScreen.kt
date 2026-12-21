package io.github.zhan9san.kite.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.Link
import io.github.zhan9san.kite.Period
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.Screen
import io.github.zhan9san.kite.SessionSummary
import io.github.zhan9san.kite.sessionList
import java.time.LocalDate
import java.time.ZoneId

/** Home: your chats with Claude on the current Mac, the ones waiting for you first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionsScreen(model: KiteViewModel) {
    val host by model.host.collectAsStateWithLifecycle()
    val hosts by model.hosts.collectAsStateWithLifecycle()
    val connection by model.connection.collectAsStateWithLifecycle()
    val sessions by model.sessions.collectAsStateWithLifecycle()
    val loading by model.sessionsLoading.collectAsStateWithLifecycle()
    val root by model.root.collectAsStateWithLifecycle()
    val update by model.update.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var switcher by remember { mutableStateOf(false) }
    var warn by remember { mutableStateOf<SessionSummary?>(null) }
    var folder by rememberSaveable(host?.address) { mutableStateOf<String?>(null) }
    var showOlder by rememberSaveable(host?.address) { mutableStateOf(false) }
    val list = remember(sessions, folder) { sessionList(sessions, folder, LocalDate.now(), ZoneId.systemDefault()) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Box {
                        Row(
                            Modifier.clickable(onClickLabel = stringResource(R.string.switch_mac)) { switcher = true },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(host?.shownName ?: stringResource(R.string.app_name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                // Nothing to say while connected; a problem has its own banner.
                                if (connection != Link.State.Connected && problem == null) {
                                    Text(
                                        connectionLabel(connection),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
                        }
                        DropdownMenu(expanded = switcher, onDismissRequest = { switcher = false }) {
                            for (each in hosts) {
                                DropdownMenuItem(
                                    text = { Text(each.shownName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    trailingIcon = if (each.address == host?.address) ({ Icon(painterResource(R.drawable.ic_check), stringResource(R.string.current)) }) else null,
                                    onClick = {
                                        switcher = false
                                        model.switchHost(each.address)
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(stringResource(R.string.manage_macs)) }, onClick = {
                                switcher = false
                                model.navigate(Screen.Macs)
                            })
                        }
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.more)) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.refresh)) }, onClick = {
                                menu = false
                                model.refreshSessions()
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.macs)) }, onClick = {
                                menu = false
                                model.navigate(Screen.Macs)
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.about)) }, onClick = {
                                menu = false
                                model.navigate(Screen.About)
                            })
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { model.navigate(Screen.NewSession("")) },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.new_session)) },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ConnectionBanner(connection, problem, host?.shownName.orEmpty(), onRetry = { model.retry() })
            UpdateBanner(update, onUpdate = { model.installUpdate(it) }, onDismiss = { model.dismissUpdate(it) })
            PullToRefreshBox(isRefreshing = loading, onRefresh = { model.refreshSessions() }, modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    if (list.isEmpty && !loading) {
                        item {
                            if (connection == Link.State.Connected) {
                                EmptyState(stringResource(R.string.sessions_empty_title), text = stringResource(R.string.sessions_empty_text))
                            } else {
                                EmptyState(stringResource(R.string.sessions_waiting))
                            }
                        }
                    }
                    if (list.folders.size > 1) {
                        item(key = "folders") {
                            FolderChips(list.folders, list.folder, root) {
                                folder = it
                                showOlder = false
                            }
                        }
                    }
                    val open = { session: SessionSummary ->
                        if (session.recent && session.status == "idle") warn = session else model.navigate(Screen.Chat(session.id))
                    }
                    val showProject = list.folder == null
                    sessionSection(R.string.needs_you, list.needsYou, root, showProject, open)
                    sessionSection(R.string.today, list.periods[Period.Today].orEmpty(), root, showProject, open)
                    sessionSection(R.string.yesterday, list.periods[Period.Yesterday].orEmpty(), root, showProject, open)
                    sessionSection(R.string.previous_week, list.periods[Period.Week].orEmpty(), root, showProject, open)
                    val older = list.periods[Period.Older].orEmpty()
                    if (showOlder || older.size == list.periods.values.sumOf { it.size } + list.needsYou.size) {
                        sessionSection(R.string.older, older, root, showProject, open)
                    } else if (older.isNotEmpty()) {
                        item(key = "show-older") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                OutlinedButton(onClick = { showOlder = true }) { Text(stringResource(R.string.show_older, older.size)) }
                            }
                        }
                    }
                }
            }
        }
    }

    warn?.let { session ->
        AlertDialog(
            onDismissRequest = { warn = null },
            title = { Text(stringResource(R.string.warn_title)) },
            text = {
                Text(stringResource(R.string.warn_text, ago(session.updated)))
            },
            confirmButton = {
                TextButton(onClick = {
                    warn = null
                    model.navigate(Screen.Chat(session.id))
                }) { Text(stringResource(R.string.open_anyway)) }
            },
            dismissButton = { TextButton(onClick = { warn = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun LazyListScope.sessionSection(
    @StringRes title: Int,
    sessions: List<SessionSummary>,
    root: String,
    showProject: Boolean,
    onOpen: (SessionSummary) -> Unit,
) {
    if (sessions.isEmpty()) return
    item(key = "header:$title") {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 6.dp),
        )
    }
    items(sessions, key = { it.id }) { session ->
        SessionRow(session, root, showProject) { onOpen(session) }
    }
}

@Composable
private fun FolderChips(folders: List<String>, selected: String?, root: String, onSelect: (String?) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "all") {
            FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.all)) })
        }
        items(folders, key = { it }) { folder ->
            FilterChip(selected = folder == selected, onClick = { onSelect(folder) }, label = { Text(projectName(folder, root)) })
        }
    }
}

/** A chat: its project's initial, its title, a line on what is happening, and when it last changed. */
@Composable
private fun SessionRow(session: SessionSummary, root: String, showProject: Boolean, onClick: () -> Unit) {
    val project = projectName(session.folder, root)
    val line = when (session.status) {
        "running" -> stringResource(R.string.status_running)
        "waiting" -> stringResource(R.string.status_waiting)
        else -> listOfNotNull(project.takeIf { showProject }, stringResource(R.string.active_elsewhere).takeIf { session.recent }).joinToString(" · ")
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ProjectAvatar(project)
        Column(Modifier.weight(1f)) {
            Text(session.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (session.status == "waiting") MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(shortTime(session.updated), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (session.status) {
                "running" -> CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                "waiting" -> Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape))
            }
        }
    }
}
