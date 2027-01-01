package io.github.zhan9san.kite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.zhan9san.kite.KiteViewModel
import io.github.zhan9san.kite.PairingState
import io.github.zhan9san.kite.R

/** The first screen, and Add a computer: three steps ending in scanning the QR code kite pair shows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairScreen(model: KiteViewModel) {
    val state by model.pairing.collectAsStateWithLifecycle()
    val hosts by model.hosts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    var pasted by remember { mutableStateOf("") }
    var pasting by rememberSaveable { mutableStateOf(false) }
    val working = state is PairingState.Working
    val first = hosts.isEmpty()

    Scaffold(
        topBar = {
            if (!first) {
                TopAppBar(
                    title = { Text(stringResource(R.string.add_mac)) },
                    navigationIcon = {
                        IconButton(onClick = { model.back() }, enabled = !working) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                        }
                    },
                )
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (first) {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    KiteLogo()
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                    Text(
                        stringResource(R.string.pair_subtitle),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Step(1, stringResource(if (first) R.string.pair_step_install else R.string.pair_step_install_other), stringResource(R.string.pair_step_install_text)) {
                Command(stringResource(R.string.pair_install_commands), stringResource(R.string.pair_on_mac))
                Command(stringResource(R.string.pair_install_commands_linux), stringResource(R.string.pair_on_linux))
            }
            Step(2, stringResource(R.string.pair_step_pair), stringResource(R.string.pair_step_pair_text)) {
                Command(stringResource(R.string.pair_command))
            }
            Step(3, stringResource(R.string.pair_step_scan))
            Button(
                onClick = {
                    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                    GmsBarcodeScanning.getClient(context, options).startScan()
                        .addOnSuccessListener { barcode -> barcode.rawValue?.let { model.pair(it) } }
                        .addOnFailureListener { error ->
                            pasting = true
                            model.message.value = resources.getString(R.string.pair_scanner_error, error.message)
                        }
                },
                enabled = !working,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Icon(painterResource(R.drawable.ic_qr_code_scanner), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                Text(stringResource(R.string.pair_scan))
            }
            when (val s = state) {
                is PairingState.Working -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.pair_working))
                    }
                    Text(stringResource(R.string.pair_check_code), style = MaterialTheme.typography.bodyMedium)
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(
                            s.fingerprint,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    TextButton(onClick = { model.cancelPairing() }, modifier = Modifier.align(Alignment.End)) {
                        Text(stringResource(R.string.cancel))
                    }
                }
                is PairingState.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                PairingState.Idle -> Unit
            }
            if (pasting) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = pasted,
                        onValueChange = { pasted = it },
                        label = { Text(stringResource(R.string.pair_paste_label)) },
                        placeholder = { Text(stringResource(R.string.pair_paste_hint)) },
                        singleLine = true,
                        enabled = !working,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedButton(onClick = { model.pair(pasted) }, enabled = !working && pasted.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.pair_button))
                    }
                }
            } else {
                TextButton(onClick = { pasting = true }, enabled = !working, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(R.string.pair_paste_instead))
                }
            }
        }
    }
}

@Composable
private fun Step(number: Int, title: String, text: String? = null, commands: @Composable () -> Unit = {}) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text(number.toString(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            commands()
        }
    }
}

/** Commands to type on the computer, under a [label] when there is a choice. */
@Composable
private fun Command(command: String, label: String? = null) {
    if (label != null) Text(label, style = MaterialTheme.typography.labelLarge)
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text(command, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
    }
}
