package ph.notifly.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

/** Passwords intentionally stay out of saved state, preferences and the app PIN. */
@Composable
internal fun BackupPasswordDialog(exporting: Boolean, onDismiss: () -> Unit, onContinue: (CharArray, Boolean) -> Unit, scheduled: Boolean = false) {
    val password = remember { TextFieldState() }
    val confirmation = remember { TextFieldState() }
    val lengthError = password.text.isNotEmpty() && password.text.length !in 12..128
    val mismatch = exporting && confirmation.text.isNotEmpty() && password.text.toString() != confirmation.text.toString()
    val valid = password.text.length in 12..128 && (!exporting || password.text.toString() == confirmation.text.toString())
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (scheduled) "Set up weekly backups" else if (exporting) "Encrypt backup" else "Unlock backup") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            ProtectSensitiveWindow()
            Text(if (scheduled) "Choose a password of 12 to 128 characters that you don't use anywhere else. Notifly keeps it encrypted on this phone. You need it to restore, and it cannot be recovered.\n\nA folder on this phone is lost with the phone. A memory card or USB drive is safer."
                else if (exporting) "Use a separate password of 12 to 128 characters. You need it to restore this backup on any device, and it cannot be recovered."
                else "Enter the password used when this backup was created. You see what the file holds before anything is replaced.")
            OutlinedSecureTextField(password, label = { Text("Backup password") }, isError = lengthError,
                supportingText = { Text(if (lengthError) "Use 12 to 128 characters." else "12 to 128 characters") })
            if (exporting) OutlinedSecureTextField(confirmation, label = { Text("Confirm password") }, isError = mismatch,
                supportingText = if (mismatch) { { Text("Passwords don't match.") } } else null)
            else TextButton(onClick = { onContinue(charArrayOf(), true) }) { Text("Choose an older unencrypted ZIP") }
        } },
        confirmButton = { TextButton(enabled = valid, onClick = { onContinue(password.text.toString().toCharArray(), false) }) { Text(if (scheduled) "Choose folder" else "Choose file") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
