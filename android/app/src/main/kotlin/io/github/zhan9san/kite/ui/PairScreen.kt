package io.github.zhan9san.kite.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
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

@Composable
fun PairScreen(model: KiteViewModel) {
    val state by model.pairing.collectAsStateWithLifecycle()
    val hosts by model.hosts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    var pasted by remember { mutableStateOf("") }
    val working = state == PairingState.Working

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.systemBarsPadding().imePadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (hosts.isEmpty()) {
                Spacer(Modifier.height(24.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.displaySmall)
            } else {
                TextButton(onClick = { model.back() }, enabled = !working) { Text(stringResource(R.string.cancel)) }
                Text(stringResource(R.string.add_mac), style = MaterialTheme.typography.displaySmall)
            }
            Text(stringResource(R.string.pair_subtitle), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.pair_instructions),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.pair_command), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
            Button(
                onClick = {
                    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                    GmsBarcodeScanning.getClient(context, options).startScan()
                        .addOnSuccessListener { barcode -> barcode.rawValue?.let { model.pair(it) } }
                        .addOnFailureListener { error -> model.message.value = resources.getString(R.string.pair_scanner_error, error.message) }
                },
                enabled = !working,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.pair_scan)) }
            Text(stringResource(R.string.pair_paste_label), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = pasted,
                onValueChange = { pasted = it },
                placeholder = { Text(stringResource(R.string.pair_paste_hint)) },
                singleLine = true,
                enabled = !working,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { model.pair(pasted) }, enabled = !working && pasted.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.pair_button))
            }
            when (val s = state) {
                PairingState.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.pair_working))
                }
                is PairingState.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
                PairingState.Idle -> Unit
            }
        }
    }
}
