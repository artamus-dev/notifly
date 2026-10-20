package ph.notifly.ui

import android.content.ComponentName
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject
import ph.notifly.data.local.AppBackup
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.AppPreferences
import kotlin.time.Clock

@Composable
actual fun rememberAppBackup(onMessage: suspend (String) -> Unit): AppBackupFiles {
    val activity = LocalContext.current.let { ComponentName(it, it.javaClass) }
    val context = LocalContext.current.applicationContext
    val database = koinInject<AppDatabase>()
    val preferences = koinInject<AppPreferences>()
    val scope = rememberCoroutineScope()
    val message by rememberUpdatedState(onMessage)
    var busy by remember { mutableStateOf(false) }
    var passwordRequest by remember { mutableStateOf<Boolean?>(null) }
    var password by remember { mutableStateOf(charArrayOf()) }
    var legacy by remember { mutableStateOf(false) }
    val authorize = rememberSensitiveAction { password.fill('\u0000'); busy = false }
    DisposableEffect(Unit) { onDispose { password.fill('\u0000') } }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) { password.fill('\u0000'); busy = false }
        if (uri != null) authorize { val secret = password.copyOf(); scope.launch {
            try {
                val prefs = preferences.backup()
                withContext(Dispatchers.IO) {
                    AppBackup.export(context, prefs, checkNotNull(context.contentResolver.openOutputStream(uri, "wt")), secret)
                }
                message("Encrypted backup saved. Keep its password separately.")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message("Couldn't save the backup. The file may be incomplete; back up again to retry.") }
            finally { secret.fill('\u0000'); password.fill('\u0000'); busy = false }
        } }
    }
    val restorer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) { password.fill('\u0000'); busy = false }
        if (uri != null) authorize { val secret = password.copyOf(); scope.launch {
            val staged = try {
                withContext(Dispatchers.IO) { AppBackup.stage(context, checkNotNull(context.contentResolver.openInputStream(uri)), secret, legacy) }
            } catch (e: CancellationException) { secret.fill('\u0000'); throw e }
            catch (_: Exception) {
                secret.fill('\u0000')
                busy = false
                password.fill('\u0000')
                message("Couldn't unlock or validate this backup. Check its password and file. Your data was not changed.")
                return@launch
            }
            secret.fill('\u0000'); password.fill('\u0000')
            val previous = preferences.backup()
            try { preferences.restore(staged.preferences) }
            catch (e: CancellationException) { AppBackup.discard(staged); throw e }
            catch (_: Exception) {
                AppBackup.discard(staged)
                busy = false
                message("Couldn't restore this backup. Your data was not changed.")
                return@launch
            }
            // Once the live database is closed the app must restart, so finish even if the screen goes away.
            withContext(NonCancellable + Dispatchers.IO) {
                var replaced = false
                try {
                    replaced = runCatching { AppBackup.replace(context, staged, database) }.getOrDefault(false)
                    if (!replaced) {
                        AppBackup.discard(staged)
                        runCatching { preferences.restore(previous) }
                    }
                } finally { AppBackup.restart(context, activity, failed = !replaced) }
            }
        } }
    }
    if (passwordRequest != null) BackupPasswordDialog(passwordRequest == true, onDismiss = { passwordRequest = null }, onContinue = { secret, old ->
        val exporting = passwordRequest == true
        passwordRequest = null
        password.fill('\u0000'); password = secret; legacy = old; busy = true
        try {
            if (exporting) exporter.launch("notifly_backup_${Clock.System.now().epochSeconds}.notifly")
            else restorer.launch(arrayOf("application/octet-stream", "application/zip"))
        } catch (_: Exception) { password.fill('\u0000'); busy = false; scope.launch { message("No file picker is available on this device.") } }
    })
    return AppBackupFiles(available = true, busy = busy,
        export = { passwordRequest = true },
        restore = { passwordRequest = false })
}
