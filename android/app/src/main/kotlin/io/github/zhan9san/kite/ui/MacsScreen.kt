package io.github.zhan9san.kite.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.Host
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.R

/** Every paired Mac: tap one to switch to it, rename or remove it from its menu, or add another. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MacsScreen(model: KiteViewModel) {
    val hosts by model.hosts.collectAsStateWithLifecycle()
    val current by model.host.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<Host?>(null) }
    var removing by remember { mutableStateOf<Host?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.macs)) },
                navigationIcon = { IconButton(onClick = { model.back() }) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { model.addHost() },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.add_mac)) },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            items(hosts, key = { it.address }) { host ->
                val isCurrent = host.address == current?.address
                MacRow(
                    host,
                    isCurrent,
                    onClick = { if (isCurrent) model.back() else model.switchHost(host.address) },
                    onRename = { renaming = host },
                    onRemove = { removing = host },
                )
            }
        }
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
                }) { Text(stringResource(R.string.remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun MacRow(host: Host, isCurrent: Boolean, onClick: () -> Unit, onRename: () -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val details = listOfNotNull(
        stringResource(R.string.current).takeIf { isCurrent },
        host.label?.let { stringResource(R.string.own_name, host.name) },
    )
    ListItem(
        headlineContent = { Text(host.shownName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (details.isEmpty()) null else ({ Text(details.joinToString(" · ")) }),
        leadingContent = {
            Icon(
                painterResource(R.drawable.ic_laptop),
                contentDescription = null,
                tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.mac_options, host.shownName))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = {
                        menu = false
                        onRename()
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.remove)) }, onClick = {
                        menu = false
                        onRemove()
                    })
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}
