package io.github.zhan9san.kite.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.Host
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.Link
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.Screen
import io.github.zhan9san.kite.SessionSummary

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
    var renaming by remember { mutableStateOf<Host?>(null) }
    var removing by remember { mutableStateOf<Host?>(null) }
    var warn by remember { mutableStateOf<SessionSummary?>(null) }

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
                                Text(
                                    connectionLabel(connection),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (connection == Link.State.Connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
                        }
                        DropdownMenu(expanded = switcher, onDismissRequest = { switcher = false }) {
                            for (each in hosts) {
                                DropdownMenuItem(
                                    text = { Text(each.shownName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    trailingIcon = if (each.address == host?.address) ({ Text("✓") }) else null,
                                    onClick = {
                                        switcher = false
                                        model.switchHost(each.address)
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(stringResource(R.string.add_mac)) }, onClick = {
                                switcher = false
                                model.addHost()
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
                            DropdownMenuItem(text = { Text(stringResource(R.string.rename_menu)) }, onClick = {
                                menu = false
                                renaming = host
                            })
                            DropdownMenuItem(text = { Text(stringResource(R.string.remove_menu)) }, onClick = {
                                menu = false
                                removing = host
                            })
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { model.navigate(Screen.NewSession("")) }) { Text(stringResource(R.string.new_session)) }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            ConnectionBanner(connection, problem, host?.shownName.orEmpty(), onRetry = { model.retry() })
            UpdateBanner(update, onUpdate = { model.installUpdate(it) }, onDismiss = { model.dismissUpdate(it) })
            PullToRefreshBox(isRefreshing = loading, onRefresh = { model.refreshSessions() }, modifier = Modifier.weight(1f).fillMaxWidth()) {
                val groups = sessions.groupBy { it.folder }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    if (sessions.isEmpty() && !loading) {
                        item {
                            Text(
                                if (connection == Link.State.Connected) stringResource(R.string.sessions_empty, root) else stringResource(R.string.sessions_waiting),
                                modifier = Modifier.padding(24.dp),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                    for ((folder, list) in groups) {
                        item(key = "folder:$folder") {
                            Text(
                                folder.ifEmpty { root },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
                            )
                        }
                        items(list, key = { it.id }) { session ->
                            SessionRow(session) {
                                if (session.recent && session.status == "idle") warn = session else model.navigate(Screen.Chat(session.id))
                            }
                            HorizontalDivider()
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

    renaming?.let { target ->
        var name by remember(target.address) { mutableStateOf(target.shownName) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename_title)) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    supportingText = { Text(stringResource(R.string.rename_hint, target.name)) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    renaming = null
                    model.renameHost(target.address, name)
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    removing?.let { target ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.remove_title, target.shownName)) },
            text = { Text(stringResource(R.string.remove_text)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    model.removeHost(target.address)
                }) { Text(stringResource(R.string.remove)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun SessionRow(session: SessionSummary, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(session.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val elsewhere = stringResource(R.string.active_elsewhere)
            val details = listOfNotNull(ago(session.updated), session.branch, if (session.recent) elsewhere else null)
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        StatusPill(session.status)
    }
}

@Composable
fun StatusPill(status: String) {
    val (label, color) = when (status) {
        "running" -> stringResource(R.string.status_running) to MaterialTheme.colorScheme.primary
        "waiting" -> stringResource(R.string.status_waiting) to Color(0xFFE65100)
        else -> return
    }
    Surface(color = color.copy(alpha = 0.15f), shape = RoundedCornerShape(50)) {
        Text(label, color = color, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}
