package io.github.zhan9san.kite.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.Link
import io.github.zhan9san.kite.R
import io.github.zhan9san.kite.Screen
import io.github.zhan9san.kite.UpdateState

@Composable
fun KiteApp(model: KiteViewModel, onFinish: () -> Unit) {
    val screen by model.screen.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val hosts by model.hosts.collectAsStateWithLifecycle()
    val update by model.update.collectAsStateWithLifecycle()
    val pairOffer by model.pairOffer.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        model.message.value = null
        snackbar.showSnackbar(text)
    }

    // Pairing goes back only when it was opened to add another host.
    // Android's installer asks before updating; show its screen once Kite is in front.
    LaunchedEffect(update) {
        val confirm = update as? UpdateState.Confirm ?: return@LaunchedEffect
        model.confirmingUpdate()
        context.startActivity(confirm.intent)
    }

    BackHandler(enabled = screen != Screen.Sessions && (screen != Screen.Pair || hosts.isNotEmpty())) {
        if (!model.back()) onFinish()
    }

    Box(Modifier.fillMaxSize()) {
        when (val current = screen) {
            Screen.Pair -> PairScreen(model)
            Screen.Sessions -> SessionsScreen(model)
            is Screen.NewSession -> NewSessionScreen(model, current.path)
            is Screen.Chat -> ChatScreen(model)
            Screen.Macs -> MacsScreen(model)
            Screen.About -> AboutScreen(model)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    // A pairing link from outside the app pairs only once the person agrees.
    pairOffer?.let { offer ->
        AlertDialog(
            onDismissRequest = { model.dismissPairOffer() },
            title = { Text(stringResource(R.string.pair_offer_title, offer.mac.take(60))) },
            text = { Text(stringResource(R.string.pair_offer_text)) },
            confirmButton = { TextButton(onClick = { model.acceptPairOffer() }) { Text(stringResource(R.string.pair_button)) } },
            dismissButton = { TextButton(onClick = { model.dismissPairOffer() }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** "Connected", "Connecting…" or "Offline"; [ConnectionBanner] says why. */
@Composable
fun connectionLabel(state: Link.State): String = when (state) {
    Link.State.Connected -> stringResource(R.string.connected)
    Link.State.Connecting -> stringResource(R.string.connecting)
    Link.State.Offline, is Link.State.Failed -> stringResource(R.string.offline)
}

/** "Just now" or "5 minutes ago", in the phone's language. */
@Composable
fun ago(millis: Long): String {
    val now = System.currentTimeMillis()
    if (now - millis < android.text.format.DateUtils.MINUTE_IN_MILLIS) return stringResource(R.string.just_now)
    return android.text.format.DateUtils.getRelativeTimeSpanString(millis, now, android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()
}
