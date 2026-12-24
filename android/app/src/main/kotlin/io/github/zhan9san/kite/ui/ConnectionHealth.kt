package io.github.zhan9san.kite.ui

import android.os.SystemClock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.Health
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.Link
import io.github.zhan9san.kite.NetworkKind
import io.github.zhan9san.kite.Path
import io.github.zhan9san.kite.R
import kotlinx.coroutines.delay

/**
 * The small line under a title: [name], then the connection when it is
 * relayed, slow or late. It reads the health itself, so a change every second
 * redraws only this line.
 */
@Composable
fun ConnectionLine(model: KiteViewModel, name: String? = null) {
    val connection by model.connection.collectAsStateWithLifecycle()
    val health by model.health.collectAsStateWithLifecycle()
    ConnectionLine(health.takeIf { connection == Link.State.Connected }, name)
}

@Composable
fun ConnectionLine(health: Health?, name: String?) {
    val late = health?.lateSeconds
    val parts = when {
        late != null -> listOf(stringResource(R.string.net_no_reply, late))
        health?.notable == true -> listOfNotNull(health.path?.let { pathLabel(it) }, health.latencyMillis?.let { stringResource(R.string.net_millis, it) })
        else -> emptyList()
    }
    val text = (listOfNotNull(name) + parts).joinToString(" · ")
    if (text.isEmpty()) return
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (late != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Labels and values for Details: the connection now, or as it last was. */
@Composable
fun connectionFacts(model: KiteViewModel): List<Pair<String, String>> {
    val health by model.health.collectAsStateWithLifecycle()
    val network by model.network.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = SystemClock.elapsedRealtime()
        }
    }
    return connectionFacts(health, network, now)
}

@Composable
fun connectionFacts(health: Health, network: NetworkKind, now: Long): List<Pair<String, String>> {
    val unknown = stringResource(R.string.net_unknown)
    return listOf(
        stringResource(R.string.net_connection) to (health.path?.let { pathLabel(it) } ?: unknown),
        stringResource(R.string.net_latency) to (health.latencyMillis?.let { stringResource(R.string.net_millis, it) } ?: unknown),
        stringResource(R.string.net_phone) to stringResource(
            when (network) {
                NetworkKind.Wifi -> R.string.net_wifi
                NetworkKind.Cellular -> R.string.net_cellular
                NetworkKind.Other -> R.string.net_other
                NetworkKind.None -> R.string.net_none
            },
        ),
        stringResource(R.string.net_last_reply) to (health.heardAt?.let { secondsAgo(maxOf(0, now - it) / 1000) } ?: unknown),
    )
}

@Composable
private fun secondsAgo(seconds: Long): String =
    if (seconds < 60) stringResource(R.string.net_seconds_ago, seconds) else stringResource(R.string.net_minutes_ago, seconds / 60)

@Composable
private fun pathLabel(path: Path): String = stringResource(if (path == Path.Direct) R.string.net_direct else R.string.net_relay)

@Composable
fun stageLabel(stage: Link.Stage): String = stringResource(
    when (stage) {
        Link.Stage.Connecting -> R.string.net_failed_connecting
        Link.Stage.Ping -> R.string.net_failed_ping
        Link.Stage.Open -> R.string.net_failed_open
    },
)
