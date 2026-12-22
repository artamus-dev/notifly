package ph.notifly.ui

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import ph.notifly.data.transfer.ReportPdfRows
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository

data class TransactionFiles(val available: Boolean, val busy: Boolean = false,
    val import: () -> Unit = {}, val export: () -> Unit = {})

@Composable
expect fun rememberTransactionFiles(
    onImport: suspend (String) -> Unit,
    onImportReport: suspend (ReportPdfRows) -> Unit = {},
    exportCsv: suspend () -> String,
    onMessage: suspend (String) -> Unit,
): TransactionFiles

@Composable
internal fun TransactionDataControls(repository: TransactionRepository, demo: Boolean, ledger: LedgerRepository? = null,
    onImport: () -> Unit, onReport: (() -> Unit)? = null, onMessage: suspend (String) -> Unit) {
    val accounts by (ledger?.observeAccounts() ?: kotlinx.coroutines.flow.flowOf(emptyList<Account>())).collectAsState(emptyList())
    val files = rememberTransactionFiles(
        onImport = {},
        exportCsv = {
            val names = repository.observeTags().first().associate { it.id to it.name }
            val tags = repository.observeTransactionTags().first().mapValues { (_, ids) -> ids.mapNotNull(names::get) }
            withContext(Dispatchers.Default) { TransactionCsv.encode(repository.observeAll().first(), accounts, tags) }
        },
        onMessage = onMessage,
    )
    val enabled = files.available && !files.busy && !demo
    val unavailable = when {
        demo -> "Switch off demo mode to import or export your transactions"
        !files.available -> "File import and export are available on Android"
        files.busy -> "Working…"
        else -> null
    }
    SettingsRow("Import transactions", unavailable ?: "Choose a CSV or a Notifly report PDF and assign each account once. Rows wait for review.",
        onClick = if (enabled) onImport else null)
    SettingsRow("Export transactions", unavailable ?: "Save a readable CSV containing financial records. Anyone with the file can read it. To move data, use an encrypted backup.",
        onClick = if (enabled) files.export else null)
    if (onReport != null) SettingsRow("Export monthly report", unavailable ?: "Preview a month, then save a designed PDF. Anyone with the file can read it.",
        onClick = if (enabled) onReport else null)
}

internal fun suggestedImportAccount(entry: TransactionCsv.Entry, destination: Boolean, accounts: List<Account>): Long? {
    val name = if (destination) entry.toAccountName else entry.accountName
    val type = if (destination) entry.toAccountType else entry.accountType
    val pkg = if (destination) entry.transaction.toApp else entry.transaction.fromApp ?: entry.transaction.sourceApp
    // Budge exports have names without account types; require an explicit choice.
    if (name != null && type == null) return null
    if (name == null) return pkg?.let { accounts.defaultFor(it, primary = false) }?.id
    return accounts.filter { !it.archived && it.name.equals(name, true) && it.type == type }.singleOrNull()?.id
}

/** File account identity is shared by expenses, income and both transfer endpoints. */
internal data class ImportAccountKey(val name: String?, val type: AccountType?, val sourceApp: String?, val destination: Boolean? = null)

internal fun importAccountKey(entry: TransactionCsv.Entry, destination: Boolean): ImportAccountKey {
    val name = if (destination) entry.toAccountName else entry.accountName
    val type = if (destination) entry.toAccountType else entry.accountType
    val pkg = if (destination) entry.transaction.toApp else entry.transaction.fromApp ?: entry.transaction.sourceApp
    // Without a name, an app may represent multiple accounts; keep transfer destinations separate.
    return ImportAccountKey(name?.trim()?.lowercase(), type.takeIf { name != null }, pkg.takeIf { name == null }, destination.takeIf { name == null })
}
