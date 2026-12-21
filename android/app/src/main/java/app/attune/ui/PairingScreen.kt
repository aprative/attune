package app.attune.ui

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.attune.crypto.B64
import app.attune.crypto.Fingerprint
import app.attune.data.PairingParseResult

@Composable
fun PairingScreen(vm: MainViewModel, onPaired: () -> Unit) {
    val context = LocalContext.current
    val pairing by vm.pairing.collectAsState()
    var text by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<PairingParseResult?>(null) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
        val current = pairing
        if (current != null) {
            Section("Paired") {
                LabelValue("Server", current.apiRoot)
                LabelValue("Device", current.deviceId.take(8))
                Text("Processor key fingerprint", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                Text(
                    groupFingerprint(Fingerprint.of(B64.decode(current.processorPublicKey))),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    "This must match the fingerprint printed by processor/scripts/verify_key.py from the attested enclave.",
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = vm::unpair, Modifier.padding(top = 12.dp)) { Text("Unpair this phone") }
            }
            return@Column
        }

        Section("Pair with your dashboard") {
            Text("Copy the pairing code shown in the dashboard and paste it here.")
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    result = null
                },
                label = { Text("Pairing code") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp).padding(top = 8.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                    text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    result = null
                }) { Text("Paste") }
                Button(onClick = { result = vm.parsePairing(text) }, enabled = text.isNotBlank()) { Text("Check") }
            }
        }

        when (val r = result) {
            is PairingParseResult.Invalid -> Section("Cannot use this code") {
                Text(r.reason, color = MaterialTheme.colorScheme.error)
            }
            is PairingParseResult.Ok -> Section("Check the processor key") {
                LabelValue("Server", r.payload.apiRoot)
                Text("Processor key fingerprint", Modifier.padding(top = 8.dp))
                Text(groupFingerprint(r.fingerprint), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Compare it with the fingerprint printed by processor/scripts/verify_key.py. Only save if they match.",
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(
                    onClick = {
                        vm.savePairing(r.payload)
                        text = ""
                        result = null
                        onPaired()
                    },
                    modifier = Modifier.padding(top = 12.dp),
                ) { Text("They match — save pairing") }
            }
            null -> Unit
        }
    }
}
