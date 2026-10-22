package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.*
import androidx.compose.runtime.*

data class AppBackupFiles(val available: Boolean, val busy: Boolean = false,
    val export: () -> Unit = {}, val restore: () -> Unit = {})

@Composable
expect fun rememberAppBackup(onMessage: suspend (String) -> Unit): AppBackupFiles

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun AppBackupControls(
    disabled: Boolean,
    onMessage: suspend (String) -> Unit,
    files: AppBackupFiles = rememberAppBackup(onMessage),
) {
    var confirmRestore by remember { mutableStateOf(false) }
    val enabled = files.available && !files.busy && !disabled
    val unavailable = when {
        disabled -> "Switch off demo mode to back up or restore your data"
        !files.available -> "Backup and restore are available on Android"
        files.busy -> "Working…"
        else -> null
    }
    SettingsRow("Back up all data", unavailable ?: "Save an encrypted, password-protected file. Notification text and your PIN are left out.",
        onClick = if (enabled) files.export else null)
    SettingsRow("Restore from backup", unavailable ?: "Replace everything in Notifly with a backup file",
        onClick = if (enabled) { { confirmRestore = true } } else null)
    if (files.busy) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        LoadingIndicator(Modifier.semantics { contentDescription = "Backing up or restoring data" })
    }
    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false },
        title = { Text("Replace all data?") },
        text = { Text("Everything in Notifly is replaced by the backup and the app restarts. Your PIN stays as it is. This cannot be undone.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { confirmRestore = false; files.restore() }) { Text("Choose backup") } },
        dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel") } },
    )
}
