package ph.notifly.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_info
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.LedgerSummary
import ph.notifly.domain.model.ScheduledBackup
import ph.notifly.domain.model.ScheduledBackupIssue
import ph.notifly.domain.model.problem
import ph.notifly.ui.theme.Space
import kotlin.time.Clock
import kotlin.time.Instant

/** A decrypted, validated backup waiting for the person's decision. Nothing on the device has changed yet. */
data class RestorePreview(val backup: LedgerSummary, val device: LedgerSummary, val syncWillPause: Boolean,
    val confirm: () -> Unit, val cancel: () -> Unit, val syncWillResume: Boolean = false)

data class AppBackupFiles(val available: Boolean, val busy: Boolean = false,
    val export: () -> Unit = {}, val restore: () -> Unit = {},
    val lastBackup: Instant? = null, val firstAdded: Instant? = null, val preview: RestorePreview? = null,
    val schedule: ScheduledBackup? = null, val setUpSchedule: () -> Unit = {}, val stopSchedule: () -> Unit = {})

@Composable
expect fun rememberAppBackup(onMessage: suspend (String) -> Unit): AppBackupFiles

const val BACKUP_STALE_DAYS = 30

data class BackupStatus(val text: String, val stale: Boolean)

/**
 * Age of the last verified backup. With none, the clock starts at the first transaction added ([firstAdded]),
 * so an empty ledger has no status and nothing to lose.
 */
fun backupStatus(lastBackup: Instant?, firstAdded: Instant?, now: Instant): BackupStatus? {
    val since = lastBackup ?: firstAdded ?: return null
    // A clock set backward must not show a negative age.
    val days = (now - since).inWholeDays.coerceAtLeast(0)
    val text = when {
        lastBackup == null -> "No backup yet"
        days == 0L -> "Last backup less than a day ago"
        days == 1L -> "Last backup 1 day ago"
        else -> "Last backup $days days ago"
    }
    return BackupStatus(text, days >= BACKUP_STALE_DAYS)
}

internal fun scheduledBackupText(schedule: ScheduledBackup?, now: Instant): String = when (schedule?.problem(now)) {
    null -> {
        if (schedule == null) "Save an encrypted file to a folder you choose, every week"
        else "Saves to your folder about once a week and keeps the newest 3"
    }
    ScheduledBackupIssue.FOLDER -> "Last weekly backup failed. Reconnect the folder, or choose it again below."
    ScheduledBackupIssue.PASSWORD -> "Last weekly backup failed. The stored password can't be read. Set it again below."
    ScheduledBackupIssue.SAVE -> "Last weekly backup failed. Notifly tries again daily. Check that the folder has free space."
    ScheduledBackupIssue.LATE -> "Weekly backup is late. Android hasn't run it. Charge the phone and allow Notifly to run in the background."
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun AppBackupControls(
    disabled: Boolean,
    onMessage: suspend (String) -> Unit,
    files: AppBackupFiles = rememberAppBackup(onMessage),
    now: Instant = remember { Clock.System.now() },
) {
    val enabled = files.available && !files.busy && !disabled
    val unavailable = when {
        disabled -> "Switch off demo mode to back up or restore your data"
        !files.available -> "Backup and restore are available on Android"
        files.busy -> "Working…"
        else -> null
    }
    val status = if (unavailable == null) backupStatus(files.lastBackup, files.firstAdded, now) else null
    val stale = status?.stale == true
    val detail = if (stale) "Back up now so recent records can be restored."
        else "Save an encrypted, password-protected file. Notification text and your PIN are left out."
    SettingsRow("Back up all data", unavailable ?: listOfNotNull(status?.text?.plus("."), detail).joinToString(" "),
        subtitleColor = if (stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        onClick = if (enabled) files.export else null,
        // The words carry the state; the icon keeps it from being color-only.
        trailingContent = if (stale) { { Icon(painterResource(Res.drawable.symbol_info), null, tint = MaterialTheme.colorScheme.error) } } else null)
    val failing = unavailable == null && files.schedule?.problem(now) != null
    SettingsRow("Weekly backup", unavailable ?: scheduledBackupText(files.schedule, now),
        subtitleColor = if (failing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        checked = files.schedule != null,
        onCheckedChange = if (enabled) { on -> if (on) files.setUpSchedule() else files.stopSchedule() } else null,
        trailingContent = if (failing) { {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Icon(painterResource(Res.drawable.symbol_info), null, tint = MaterialTheme.colorScheme.error)
                Switch(checked = true, onCheckedChange = null)
            }
        } } else null)
    if (files.schedule != null) SettingsRow("Change backup folder or password", unavailable,
        onClick = if (enabled) files.setUpSchedule else null)
    SettingsRow("Restore from backup", unavailable ?: "Check a backup file, or replace everything in Notifly with it",
        onClick = if (enabled) files.restore else null)
    if (files.busy) Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        LoadingIndicator(Modifier.semantics { contentDescription = "Backing up or restoring data" })
    }
    files.preview?.let { RestorePreviewDialog(it) }
}

@Composable
private fun RestorePreviewDialog(preview: RestorePreview) {
    val newest = preview.device.lastAdded
    val older = newest != null && (preview.backup.lastAdded?.let { it < newest } ?: true)
    AlertDialog(
        onDismissRequest = preview.cancel,
        title = { Text("Replace all data?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                LedgerSummaryBlock("Backup file", preview.backup)
                LedgerSummaryBlock("This device", preview.device)
                if (older) RestoreWarning("This backup is older than the data on this device. Anything added since is lost.")
                if (preview.syncWillPause) RestoreWarning("Server uploads will pause because this backup could not be verified for the current pairing.")
                if (preview.syncWillResume) Text("Confirmed PHP transactions in the backup will upload again. Transactions only on the server will stay there.")
                Text("Everything in Notifly is replaced by the backup and the app restarts. Your PIN stays as it is. This cannot be undone.")
            }
        },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = preview.confirm) { Text("Replace all data") } },
        dismissButton = { TextButton(onClick = preview.cancel) { Text("Cancel") } },
    )
}

@Composable
private fun LedgerSummaryBlock(label: String, summary: LedgerSummary) {
    val accounts = "${summary.accounts} ${if (summary.accounts == 1L) "account" else "accounts"}"
    val added = summary.lastAdded?.toLocalDateTime(TimeZone.currentSystemDefault())?.date
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text("${transactionCount(summary.transactions.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())} · $accounts",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Text(if (added == null) "No transactions" else "Last added ${shortDate(added)}, ${added.year}")
    }
}

@Composable
private fun RestoreWarning(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Icon(painterResource(Res.drawable.symbol_info), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
        Text(text, color = MaterialTheme.colorScheme.error)
    }
}
