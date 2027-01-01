package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ph.notifly.domain.repository.ServerIdentity
import ph.notifly.domain.repository.ServerSync
import ph.notifly.domain.repository.SyncMode

@Composable
fun ServerSyncSettings(sync: ServerSync, onEdit: ((Long) -> Unit)? = null, onReview: () -> Unit = {}, onDismiss: () -> Unit) {
    val state by sync.state.collectAsState()
    var url by remember { mutableStateOf(state.serverUrl) }
    var name by remember { mutableStateOf(state.deviceName) }
    var code by remember { mutableStateOf("") }
    var identity by remember { mutableStateOf<ServerIdentity?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var updatingConnection by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val found = identity
    AlertDialog(onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text(if (updatingConnection) "Update server connection" else "Self-hosted server") },
        text = { LazyColumn {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(state.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (updatingConnection) {
                        if (found == null) {
                            NearbyServers(sync, enabled = !state.busy) { url = it }
                            OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, enabled = !state.busy, singleLine = true)
                        } else {
                            Text(found.name)
                            Text(url)
                            Text("Fingerprint: ${found.displayFingerprint}", fontFamily = FontFamily.Monospace)
                            Text("Compare this fingerprint with the one shown on your server dashboard or by notifly pair. Confirm only if they match.")
                        }
                    } else if (state.paired) {
                        Text(state.serverName)
                        Text(state.serverUrl)
                        Text(state.deviceName)
                        Text("Fingerprint: ${state.fingerprint}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        if (state.pendingCount > 0) Text("${state.pendingCount} changes pending")
                        if (LocalSyncAttention.current.any) FilledTonalButton(enabled = !state.busy, onClick = onReview) { Text("Review changes") }
                        Text(when (state.mode) {
                            SyncMode.TWO_WAY -> "Two-way sync is on. Changes from your other devices wait for your approval before they affect this phone."
                            SyncMode.WAITING_FOR_APPROVAL -> "Two-way sync starts once this device is approved in the server dashboard."
                            SyncMode.UPLOAD_ONLY -> "Upload only. Two-way sync needs an up-to-date server with an administrator who approves devices."
                            SyncMode.UNKNOWN -> "Sync once to check whether this server supports two-way sync."
                        }, style = MaterialTheme.typography.bodySmall)
                        Text("Only confirmed transactions sync. Traffic is encrypted with TLS and pinned to the fingerprint you confirmed. It is not end-to-end encrypted: whoever runs the server can read synced transactions and the names of their accounts.", style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(enabled = !state.busy, onClick = { url = state.serverUrl; identity = null; updatingConnection = true }) {
                            Text(if (state.certificateChanged) "Check new fingerprint" else "Update server connection")
                        }
                    } else if (found == null) {
                        NearbyServers(sync, enabled = !state.busy) { url = it }
                        OutlinedTextField(url, { url = it }, label = { Text("Server URL") }, placeholder = { Text("https://192.168.1.10:6684") }, enabled = !state.busy, singleLine = true)
                    } else {
                        Text(url)
                        Text("Server: ${found.name}")
                        Text("Fingerprint: ${found.displayFingerprint}", fontFamily = FontFamily.Monospace)
                        Text("Pair only if this matches the fingerprint shown by notifly pair or the dashboard.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(name, { name = it }, label = { Text("Device name") }, enabled = !state.busy, singleLine = true)
                        OutlinedTextField(code, { code = it }, label = { Text("Pairing code") }, enabled = !state.busy, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    }
                }
            }
            if (state.paired && !updatingConnection && state.rejected.isNotEmpty()) {
                item { Text("Transactions that need attention", Modifier.padding(top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall) }
                items(state.rejected, key = { it.transactionId }) { transaction ->
                    val title = transaction.title?.takeIf { it.isNotBlank() } ?: "Transaction #${transaction.transactionId}"
                    SettingsRow(title, transaction.reason, titleMaxLines = 2, onClick = onEdit?.takeIf { transaction.title != null }?.let { edit ->
                        { edit(transaction.transactionId) }
                    })
                }
            }
        } },
        confirmButton = {
            if (updatingConnection && found == null) Button(enabled = !state.busy && url.isNotBlank(),
                onClick = { scope.launch { identity = sync.probeReplacement(url) } }) { Text("Check server") }
            else if (updatingConnection && found != null) Button(enabled = !state.busy, onClick = {
                scope.launch {
                    if (sync.trustReplacement(url, found)) {
                        identity = null
                        updatingConnection = false
                    }
                }
            }) { Text("Confirm fingerprint") }
            else if (state.paired) TextButton(enabled = !state.busy && !state.restorePaused, onClick = { scope.launch { sync.sync() } }) { Text("Sync now") }
            else if (found == null) Button(enabled = !state.busy && url.isNotBlank(), onClick = { scope.launch { identity = sync.probe(url) } }) { Text("Check server") }
            else Button(enabled = !state.busy && name.isNotBlank() && code.isNotBlank(), onClick = { val submitted = code; code = ""; scope.launch { sync.pair(url, submitted, name, found) } }) { Text("Pair") }
        },
        dismissButton = {
            if (updatingConnection) TextButton(enabled = !state.busy, onClick = {
                if (found == null) updatingConnection = false else identity = null
            }) { Text(if (found == null) "Cancel" else "Back") }
            else if (state.paired) TextButton(enabled = !state.busy, onClick = { confirmDisconnect = true }) { Text("Disconnect") }
            else if (found == null) TextButton(enabled = !state.busy, onClick = onDismiss) { Text("Cancel") }
            else TextButton(enabled = !state.busy, onClick = { identity = null; code = "" }) { Text("Back") }
        })
    if (confirmDisconnect) AlertDialog(onDismissRequest = { confirmDisconnect = false }, title = { Text("Disconnect server?") }, text = { Text("This removes this app's credential. Ledger data and server registration remain intact.") }, confirmButton = { TextButton(onClick = { confirmDisconnect = false; scope.launch { sync.disconnect(); onDismiss() } }) { Text("Disconnect") } }, dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } })
}

@Composable
private fun NearbyServers(sync: ServerSync, enabled: Boolean, onPick: (String) -> Unit) {
    val servers by sync.nearbyServers.collectAsStateWithLifecycle(emptyList())
    if (servers.isEmpty()) Text("No servers found on this network yet. You can enter the URL below.", style = MaterialTheme.typography.bodySmall)
    else SettingsGroup {
        servers.forEach { server ->
            SettingsRow(server.name, server.url, titleMaxLines = 2, onClick = { onPick(server.url) }.takeIf { enabled })
        }
    }
}
