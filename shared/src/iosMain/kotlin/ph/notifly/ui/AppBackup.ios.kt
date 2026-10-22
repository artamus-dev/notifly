package ph.notifly.ui

import androidx.compose.runtime.Composable

@Composable
actual fun rememberAppBackup(onMessage: suspend (String) -> Unit): AppBackupFiles = AppBackupFiles(available = false)
