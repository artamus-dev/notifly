package ph.notifly.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*

/** Passwords intentionally stay out of saved state, preferences and the app PIN. */
@Composable
internal fun BackupPasswordDialog(exporting: Boolean, onDismiss: () -> Unit, onContinue: (CharArray, Boolean) -> Unit) {
    val password = remember { TextFieldState() }
    val confirmation = remember { TextFieldState() }
    val lengthError = password.text.isNotEmpty() && password.text.length !in 12..128
    val mismatch = exporting && confirmation.text.isNotEmpty() && password.text.toString() != confirmation.text.toString()
    val valid = password.text.length in 12..128 && (!exporting || password.text.toString() == confirmation.text.toString())
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (exporting) "Encrypt backup" else "Unlock backup") },
        text = { Column {
            ProtectSensitiveWindow()
            Text(if (exporting) "Use a separate password of 12 to 128 characters. You need it to restore this backup on any device, and it cannot be recovered."
                else "Enter the password used when this backup was created. You see what the file holds before anything is replaced.")
            OutlinedSecureTextField(password, label = { Text("Backup password") }, isError = lengthError,
                supportingText = { Text(if (lengthError) "Use 12 to 128 characters." else "12 to 128 characters") })
            if (exporting) OutlinedSecureTextField(confirmation, label = { Text("Confirm password") }, isError = mismatch,
                supportingText = if (mismatch) { { Text("Passwords don't match.") } } else null)
            else TextButton(onClick = { onContinue(charArrayOf(), true) }) { Text("Choose an older unencrypted ZIP") }
        } },
        confirmButton = { TextButton(enabled = valid, onClick = { onContinue(password.text.toString().toCharArray(), false) }) { Text("Choose file") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
