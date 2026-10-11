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
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) busy = false
        if (uri != null) scope.launch {
            try {
                val prefs = preferences.backup()
                withContext(Dispatchers.IO) {
                    AppBackup.export(context, prefs, checkNotNull(context.contentResolver.openOutputStream(uri, "wt")))
                }
                message("Backup saved. Keep it somewhere private; it holds your financial records.")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message("Couldn't save the backup. The file may be incomplete; back up again to retry.") }
            finally { busy = false }
        }
    }
    val restorer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) busy = false
        if (uri != null) scope.launch {
            val staged = try {
                withContext(Dispatchers.IO) { AppBackup.stage(context, checkNotNull(context.contentResolver.openInputStream(uri))) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                busy = false
                message("Couldn't restore this file. Choose a Notifly backup made by this or an older version of the app.")
                return@launch
            }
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
        }
    }
    return AppBackupFiles(available = true, busy = busy,
        export = {
            busy = true
            try { exporter.launch("notifly_backup_${Clock.System.now().epochSeconds}.zip") }
            catch (_: Exception) { busy = false; scope.launch { message("No file picker is available on this device.") } }
        },
        restore = {
            busy = true
            try { restorer.launch(arrayOf("application/zip", "application/octet-stream")) }
            catch (_: Exception) { busy = false; scope.launch { message("No file picker is available on this device.") } }
        })
}
