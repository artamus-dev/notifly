package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ph.notifly.domain.repository.ServerIdentity
import ph.notifly.domain.repository.ServerSync

@Composable
fun ServerSyncSettings(sync: ServerSync, onDismiss: () -> Unit) {
    val state by sync.state.collectAsState()
    var url by remember { mutableStateOf(state.serverUrl) }
    var name by remember { mutableStateOf(state.deviceName) }
    var code by remember { mutableStateOf("") }
    var identity by remember { mutableStateOf<ServerIdentity?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val found = identity
    AlertDialog(onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text("Self-hosted server") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.message)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (state.paired) {
                Text(state.serverName)
                Text(state.serverUrl)
                Text(state.deviceName)
                Text("Fingerprint: ${state.fingerprint}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                if (state.pendingCount > 0) Text("${state.pendingCount} changes pending")
                Text("Only confirmed transactions sync. Traffic is encrypted with TLS and pinned to the fingerprint you confirmed.", style = MaterialTheme.typography.bodySmall)
            } else if (found == null) {
                OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, placeholder = { Text("https://192.168.1.10:6684") }, enabled = !state.busy, singleLine = true)
            } else {
                Text(url)
                Text("Server: ${found.name}")
                Text("Fingerprint: ${found.displayFingerprint}", fontFamily = FontFamily.Monospace)
                Text("Pair only if this matches the fingerprint shown by notifly pair or the dashboard.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it }, label = { Text("Device name") }, enabled = !state.busy, singleLine = true)
                OutlinedTextField(code, { code = it }, label = { Text("Pairing code") }, enabled = !state.busy, singleLine = true, visualTransformation = PasswordVisualTransformation())
            }
        } },
        confirmButton = {
            if (state.paired) TextButton(enabled = !state.busy, onClick = { scope.launch { sync.sync() } }) { Text("Sync now") }
            else if (found == null) Button(enabled = !state.busy && url.isNotBlank(), onClick = { scope.launch { identity = sync.probe(url) } }) { Text("Check server") }
            else Button(enabled = !state.busy && name.isNotBlank() && code.isNotBlank(), onClick = { val submitted = code; code = ""; scope.launch { sync.pair(url, submitted, name, found) } }) { Text("Pair") }
        },
        dismissButton = {
            if (state.paired) TextButton(enabled = !state.busy, onClick = { confirmDisconnect = true }) { Text("Disconnect") }
            else if (found == null) TextButton(enabled = !state.busy, onClick = onDismiss) { Text("Cancel") }
            else TextButton(enabled = !state.busy, onClick = { identity = null; code = "" }) { Text("Back") }
        })
    if (confirmDisconnect) AlertDialog(onDismissRequest = { confirmDisconnect = false }, title = { Text("Disconnect server?") }, text = { Text("This removes this app's credential. Ledger data and server registration remain intact.") }, confirmButton = { TextButton(onClick = { confirmDisconnect = false; scope.launch { sync.disconnect(); onDismiss() } }) { Text("Disconnect") } }, dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } })
}
