package io.github.zhan9san.kite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.UpdateState
import io.github.zhan9san.kite.apkUrl

/** The app's update, above the session list; nothing when there is none. */
@Composable
fun UpdateBanner(state: UpdateState, onUpdate: (String) -> Unit, onDismiss: (String) -> Unit) {
    val text = when (state) {
        UpdateState.None -> return
        is UpdateState.Available -> stringResource(R.string.update_available, state.version)
        is UpdateState.MacBehind -> stringResource(R.string.update_mac_behind, state.version)
        is UpdateState.Downloading -> stringResource(R.string.update_downloading, state.version)
        is UpdateState.Confirm -> stringResource(R.string.update_installing, state.version)
        is UpdateState.Installing -> stringResource(R.string.update_installing, state.version)
        is UpdateState.Failed -> stringResource(R.string.update_failed, state.version, state.message)
    }
    val uri = LocalUriHandler.current
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
            if (state is UpdateState.Downloading) {
                val percent = state.percent
                val bar = Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp, bottom = 8.dp)
                if (percent == null) LinearProgressIndicator(bar) else LinearProgressIndicator({ percent / 100f }, bar)
            }
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (state) {
                    is UpdateState.Available -> {
                        TextButton(onClick = { onDismiss(state.version) }) { Text(stringResource(R.string.later)) }
                        TextButton(onClick = { onUpdate(state.version) }) { Text(stringResource(R.string.update)) }
                    }
                    is UpdateState.MacBehind -> TextButton(onClick = { onDismiss(state.version) }) { Text(stringResource(R.string.hide)) }
                    is UpdateState.Failed -> {
                        TextButton(onClick = { uri.openUri(apkUrl(state.version)) }) { Text(stringResource(R.string.update_download)) }
                        TextButton(onClick = { onDismiss(state.version) }) { Text(stringResource(R.string.later)) }
                        TextButton(onClick = { onUpdate(state.version) }) { Text(stringResource(R.string.retry)) }
                    }
                    else -> Unit
                }
            }
        }
    }
}
