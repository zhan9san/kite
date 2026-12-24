package io.github.zhan9san.kite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.Link
import io.github.zhan9san.kite.R

/**
 * Says in plain words that [mac] cannot be reached, while the app keeps
 * trying. The technical reason stays behind Details.
 */
@Composable
fun ConnectionBanner(model: KiteViewModel) {
    val state by model.connection.collectAsStateWithLifecycle()
    val problem by model.problem.collectAsStateWithLifecycle()
    val host by model.host.collectAsStateWithLifecycle()
    val failed = problem ?: return
    if (state == Link.State.Connected) return
    ConnectionBanner(state, failed, host?.shownName.orEmpty(), facts = { connectionFacts(model) }, onRetry = { model.retry() })
}

/** [facts] is asked for only while Details is open. */
@Composable
fun ConnectionBanner(state: Link.State, problem: Link.State.Failed, mac: String, facts: @Composable () -> List<Pair<String, String>>, onRetry: () -> Unit) {
    var details by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(end = 8.dp)) {
                Icon(painterResource(R.drawable.ic_cloud_off), contentDescription = null)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.cant_reach, mac), style = MaterialTheme.typography.bodyMedium)
                    if (details) {
                        Text(problem.message, style = MaterialTheme.typography.bodySmall)
                        for ((label, value) in listOf(stringResource(R.string.net_failed_at) to stageLabel(problem.stage)) + facts()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.4f))
                                Text(value, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(0.6f))
                            }
                        }
                    }
                }
            }
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { details = !details }) {
                    Text(stringResource(if (details) R.string.hide_details else R.string.details))
                }
                if (state == Link.State.Connecting) {
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.connecting), style = MaterialTheme.typography.labelLarge)
                    }
                } else {
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
                }
            }
        }
    }
}
