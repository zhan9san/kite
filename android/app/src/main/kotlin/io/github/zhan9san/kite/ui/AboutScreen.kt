package io.github.zhan9san.kite.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.UpdateCheck

private const val REPOSITORY = "https://github.com/zhan9san/kite"

/** Versions, this phone's ID on the current Mac, a manual update check, and links. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(model: KiteViewModel) {
    val host by model.host.collectAsStateWithLifecycle()
    val hostVersion by model.hostVersion.collectAsStateWithLifecycle()
    val check by model.updateCheck.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.about_title)) },
                navigationIcon = { IconButton(onClick = { model.back() }) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.about_app)) },
                trailingContent = { Text(model.appVersion, style = MaterialTheme.typography.bodyLarge) },
            )
            host?.let { current ->
                ListItem(
                    headlineContent = { Text(current.shownName) },
                    trailingContent = {
                        Text(hostVersion?.let { stringResource(R.string.about_kite_version, it) } ?: stringResource(R.string.offline), style = MaterialTheme.typography.bodyLarge)
                    },
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.about_phone_id, current.shownName)) },
                    supportingContent = { Text(stringResource(R.string.about_phone_id_hint)) },
                    trailingContent = { Text(current.device, style = MaterialTheme.typography.bodyLarge) },
                )
            }
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (val result = check) {
                    UpdateCheck.Idle -> Unit
                    UpdateCheck.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.checking))
                    }
                    UpdateCheck.UpToDate -> Text(stringResource(R.string.up_to_date))
                    is UpdateCheck.Install -> {
                        Text(stringResource(R.string.ready_to_install, result.version))
                        if (model.canUpdate) {
                            Button(onClick = {
                                model.installUpdate(result.version)
                                model.back()
                            }) { Text(stringResource(R.string.update)) }
                        } else {
                            Text(stringResource(R.string.debug_no_updates), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is UpdateCheck.UpgradeMac -> Text(stringResource(R.string.upgrade_mac_first, result.version, host?.shownName.orEmpty()))
                    is UpdateCheck.Failed -> Text(stringResource(R.string.check_failed, result.message), color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = { model.checkForUpdates() }, enabled = check != UpdateCheck.Checking) {
                    Text(stringResource(R.string.check_updates))
                }
            }
            HorizontalDivider()
            ListItem(headlineContent = { Text(stringResource(R.string.source_code)) }, modifier = Modifier.clickable { uri.openUri(REPOSITORY) })
            ListItem(headlineContent = { Text(stringResource(R.string.license)) }, modifier = Modifier.clickable { uri.openUri("$REPOSITORY/blob/main/LICENSE") })
        }
    }
}
