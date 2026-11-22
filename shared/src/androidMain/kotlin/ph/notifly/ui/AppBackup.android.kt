package ph.notifly.ui

import android.content.ComponentName
import android.provider.DocumentsContract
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
import ph.notifly.data.local.AndroidServerSync
import ph.notifly.data.local.AppBackup
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.LedgerSummary
import ph.notifly.domain.repository.ServerSync
import kotlin.time.Clock

@Composable
actual fun rememberAppBackup(onMessage: suspend (String) -> Unit): AppBackupFiles {
    val activity = LocalContext.current.let { ComponentName(it, it.javaClass) }
    val context = LocalContext.current.applicationContext
    val database = koinInject<AppDatabase>()
    val serverSync = koinInject<ServerSync>() as AndroidServerSync
    val preferences = koinInject<AppPreferences>()
    val scope = rememberCoroutineScope()
    val message by rememberUpdatedState(onMessage)
    var busy by remember { mutableStateOf(false) }
    var passwordRequest by remember { mutableStateOf<Boolean?>(null) }
    var password by remember { mutableStateOf(charArrayOf()) }
    var legacy by remember { mutableStateOf(false) }
    val lastBackup by preferences.lastBackup.collectAsState(null)
    var device by remember { mutableStateOf<LedgerSummary?>(null) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    var staged by remember { mutableStateOf<AppBackup.Staged?>(null) }
    val authorize = rememberSensitiveAction { password.fill('\u0000'); busy = false }
    DisposableEffect(Unit) { onDispose { password.fill('\u0000'); staged?.let(AppBackup::discard) } }
    LaunchedEffect(Unit) {
        device = try { AppBackup.summary(database) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) { password.fill('\u0000'); busy = false }
        if (uri != null) authorize { val secret = password.copyOf(); scope.launch {
            var recorded = false
            val saved = try {
                val prefs = preferences.backup()
                withContext(Dispatchers.IO) {
                    AppBackup.export(context, prefs, checkNotNull(context.contentResolver.openOutputStream(uri, "wt")), secret)
                    // The provider can fail or truncate silently, so only a file that reads back counts.
                    AppBackup.verify(checkNotNull(context.contentResolver.openInputStream(uri)), secret)
                }
                // The write can commit before a cancelled caller hears of it, so it must finish and be remembered.
                withContext(NonCancellable) { preferences.setLastBackup(Clock.System.now()); recorded = true }
                true
            } catch (e: Exception) {
                // An unverified file must not be left looking like a backup; a recorded one must never be deleted.
                // Providers may refuse the delete.
                if (!recorded) withContext(NonCancellable + Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) } }
                if (e is CancellationException) throw e
                recorded
            } finally { secret.fill('\u0000'); password.fill('\u0000'); busy = false }
            // Outside the try: a snackbar cancelled by leaving the screen must never delete a recorded backup.
            message(if (saved) "Encrypted backup saved and checked. Keep its password separately."
                else "Couldn't save a verified backup. Don't rely on that file. Try again.")
        } }
    }
    suspend fun replace(chosen: AppBackup.Staged) {
        // The screen owns the staged copy until the replacement below takes it; every earlier exit discards it.
        var consumed = false
        try {
            val previous = preferences.backup()
            val restored = try { preferences.restore(chosen.preferences); true }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { false }
            if (restored) {
                consumed = true
                staged = null
                // Once the live database is closed the app must restart, so finish even if the screen goes away.
                withContext(NonCancellable + Dispatchers.IO) {
                    var replaced = false
                    try {
                        replaced = runCatching { serverSync.restore(chosen) }.getOrDefault(false)
                        if (!replaced) {
                            AppBackup.discard(chosen)
                            runCatching { preferences.restore(previous) }
                        }
                    } finally { AppBackup.restart(context, activity, failed = !replaced) }
                }
            }
        } finally { if (!consumed) { staged = null; AppBackup.discard(chosen) } }
        busy = false
        message("Couldn't restore this backup. Your data was not changed.")
    }
    val restorer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) { password.fill('\u0000'); busy = false }
        if (uri != null) authorize { val secret = password.copyOf(); scope.launch {
            // Cancellation can drop the block's result after staging finished, so keep the copy where the catch can discard it.
            var created: AppBackup.Staged? = null
            val chosen = try {
                withContext(Dispatchers.IO) { AppBackup.stage(context, checkNotNull(context.contentResolver.openInputStream(uri)), secret, legacy).also { created = it } }
            } catch (e: CancellationException) { secret.fill('\u0000'); created?.let(AppBackup::discard); throw e }
            catch (_: Exception) {
                secret.fill('\u0000')
                busy = false
                password.fill('\u0000')
                message("Couldn't unlock or validate this backup. Check its password and file. Your data was not changed.")
                return@launch
            }
            secret.fill('\u0000'); password.fill('\u0000')
            staged = chosen
            val current = try { AppBackup.summary(database) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                staged = null
                AppBackup.discard(chosen)
                busy = false
                message("Couldn't read the data on this device. Your data was not changed. Try again.")
                return@launch
            }
            busy = false
            val willResume = serverSync.canResume(chosen)
            preview = RestorePreview(chosen.summary, current, serverSync.state.value.paired && !willResume,
                confirm = { preview = null; busy = true; scope.launch { replace(chosen) } },
                cancel = { preview = null; staged = null; AppBackup.discard(chosen) },
                syncWillResume = willResume)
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
        restore = { passwordRequest = false },
        lastBackup = lastBackup, firstAdded = device?.firstAdded, preview = preview)
}
