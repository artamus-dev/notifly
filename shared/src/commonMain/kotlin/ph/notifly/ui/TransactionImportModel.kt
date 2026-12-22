package ph.notifly.ui

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import ph.notifly.data.transfer.MappedCsv
import ph.notifly.data.transfer.ReportPdfRows
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.ImportUndo
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository

/** One file row after matching. [enrichment] is the reference it would add to the matched transaction; the person may exclude the row. */
internal data class PreviewRow(val index: Int, val transaction: Transaction, val match: ImportMatch) {
    val enrichment: List<NotificationIdentifier>? get() {
        val existing = match.existing ?: return null
        val refs = transaction.identifiers.orEmpty().filter { it.type == IdentifierType.REFERENCE }
        return refs.takeIf { match.kind == ImportMatchKind.MATCHED && it.isNotEmpty() && existing.identifiers.duplicateReferences().isEmpty() }
    }
    /** A matched row is always left alone unless it can fill a blank reference; a possible duplicate is the person's call. */
    val choosable get() = match.kind == ImportMatchKind.POSSIBLE_DUPLICATE || enrichment != null
}

/** Keeps the selected file, choices and atomic import alive across Activity recreation. */
internal class TransactionImportModel(private val repository: TransactionRepository, private val ledger: LedgerRepository) : ViewModel() {
    private var importJob: Job? = null
    val accounts = ledger.observeAccounts()
    var entries by mutableStateOf<List<TransactionCsv.Entry>>(emptyList())
        private set
    var mapping by mutableStateOf<Map<ImportAccountKey, Long>>(emptyMap())
        private set
    var saving by mutableStateOf(false)
        private set
    var processedRows by mutableStateOf(0)
        private set
    var importedCount by mutableStateOf<Int?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var mappedCsv: String? = null
    var mappedHeaders by mutableStateOf<List<String>>(emptyList())
        private set
    var draftMapping by mutableStateOf(ColumnMapping("", "", "", amount = ""))
        private set
    var invalidRows by mutableStateOf<List<String>>(emptyList())
        private set
    /** Facts about a whole report file, such as a table the report itself cut short. */
    var notes by mutableStateOf<List<String>>(emptyList())
        private set
    /** Rows left out of the preview because their currency differs from their account's. */
    var currencyRejected by mutableStateOf<List<String>>(emptyList())
        private set
    val savedMappings = repository.observeColumnMappings()
    var preview by mutableStateOf<List<PreviewRow>?>(null)
        private set
    var excluded by mutableStateOf<Set<Int>>(emptySet())
        private set
    var outcome by mutableStateOf<ph.notifly.domain.repository.ImportOutcome?>(null)
        private set
    var undone by mutableStateOf<ImportUndo?>(null)
        private set
    val latestBatch = repository.observeLatestImportBatch()

    fun fileError(message: String) {
        if (!saving) { clearFile(); error = message }
    }

    private fun clearFile() {
        entries = emptyList()
        mapping = emptyMap()
        processedRows = 0
        importedCount = null
        error = null
        mappedCsv = null
        mappedHeaders = emptyList()
        invalidRows = emptyList()
        notes = emptyList()
        currencyRejected = emptyList()
        preview = null
        excluded = emptySet()
        outcome = null
        undone = null
    }

    suspend fun readCsv(csv: String) {
        if (saving) return
        clearFile()
        try {
            val decoded = withContext(Dispatchers.Default) { TransactionCsv.decodeEntries(csv) }
            if (decoded.isEmpty()) { error = "This CSV has no transactions. Choose another file."; return }
            entries = decoded
        } catch (e: IllegalArgumentException) {
            if (e.message != TransactionCsv.HEADER_ERROR) { error = e.message ?: "Invalid transaction CSV. Choose another file."; return }
            // Not a Notifly or Budge export: let the person say which columns hold what.
            try {
                val headers = MappedCsv.headers(csv)
                require(headers.firstOrNull() != "Format version") { e.message ?: "Invalid transaction CSV. Choose another file." }
                mappedCsv = csv; mappedHeaders = headers; draftMapping = MappedCsv.guess(headers)
            } catch (e2: IllegalArgumentException) { error = e2.message ?: "Invalid transaction CSV. Choose another file." }
        }
    }

    /** A report PDF has no columns to map: its rows are already drafts at their own currency, and only accounts are left to choose. */
    fun readReport(report: ReportPdfRows) {
        if (saving) return
        clearFile()
        if (report.entries.isEmpty()) {
            // No rows means no row list on screen, so the reasons go into the message itself.
            val why = (report.notes + report.problems).take(3).joinToString(" ")
            error = "No transactions could be read from this report. $why Choose another file.".replace("  ", " ")
            return
        }
        entries = report.entries
        invalidRows = report.problems
        notes = report.notes
    }

    fun editMapping(mapping: ColumnMapping) { if (!saving) { draftMapping = mapping; error = null } }

    /** A saved mapping applies only when every column it names is in this file. */
    fun usable(mapping: ColumnMapping) = listOfNotNull(mapping.date, mapping.description, mapping.amount, mapping.debit, mapping.credit, mapping.reference)
        .filter { it.isNotBlank() }.all { it in mappedHeaders }

    suspend fun saveMapping(name: String) {
        try { repository.saveColumnMapping(draftMapping.copy(name = name.trim())) }
        catch (e: IllegalArgumentException) { error = e.message }
    }

    suspend fun deleteMapping(name: String) { repository.deleteColumnMapping(name) }

    suspend fun applyMapping() {
        val csv = mappedCsv ?: return
        if (saving) return
        error = null
        try {
            // Provisional: the account is chosen later, and buildPreview re-reads the file at its currency. Zero- and
            // three-decimal files only parse at their own scale, so try those when the peso scale reads nothing.
            val rows = withContext(Dispatchers.Default) {
                listOf("PHP", "JPY", "KWD").map { MappedCsv.decode(csv, draftMapping, currency = it) }
                    .let { all -> all.firstOrNull { r -> r.any { it.entry != null } } ?: all.first() }
            }
            val valid = rows.mapNotNull { it.entry }
            invalidRows = rows.mapNotNull { it.problem }
            if (valid.isEmpty()) { error = "No rows could be read with these columns. Check the date format and amount column."; return }
            entries = valid
        } catch (e: IllegalArgumentException) { error = e.message ?: "These columns don't fit this file." }
    }

    /** Back to the column choice, keeping the file. */
    fun changeMapping() { if (!saving && mappedCsv != null) { entries = emptyList(); invalidRows = emptyList(); preview = null; excluded = emptySet(); mapping = emptyMap() } }

    suspend fun buildPreview(assignments: Map<ImportAccountKey, Long?>) {
        if (saving || entries.isEmpty()) return
        val existing = repository.observeAll().first()
        val currencies = ledger.observeAccounts().first().associate { it.id to it.currency }
        val csv = mappedCsv
        if (csv != null) {
            // A bank CSV has no currency column; read its amounts at the scale of the account they go to.
            val target = currencies[assignments[importAccountKey(entries.first(), false)]] ?: Currencies.DEFAULT
            if (entries.first().transaction.currency != target) {
                val rows = try { withContext(Dispatchers.Default) { MappedCsv.decode(csv, draftMapping, currency = target) } }
                    catch (e: IllegalArgumentException) { error = e.message ?: "These columns don't fit this file."; return }
                val valid = rows.mapNotNull { it.entry }
                invalidRows = rows.mapNotNull { it.problem }
                if (valid.isEmpty()) { error = "No rows could be read as $target. Check the account's currency and the amount column."; return }
                entries = valid
            }
        }
        val rejected = mutableListOf<String>()
        val rows = withContext(Dispatchers.Default) {
            entries.mapIndexedNotNull { index, entry ->
                val t = entry.transaction.copy(accountId = requireNotNull(assignments[importAccountKey(entry, false)]),
                    toAccountId = if (entry.transaction.type == TransactionType.TRANSFER) requireNotNull(assignments[importAccountKey(entry, true)]) else null)
                val accountCurrency = currencies[t.accountId] ?: Currencies.DEFAULT
                val destinationCurrency = t.toAccountId?.let { currencies[it] ?: Currencies.DEFAULT }
                when {
                    t.currency != accountCurrency -> {
                        rejected += "Transaction ${index + 1} is in ${t.currency}, but its account is in $accountCurrency."; null
                    }
                    destinationCurrency != null && destinationCurrency != accountCurrency -> {
                        rejected += "Transaction ${index + 1} moves money between ${accountCurrency} and $destinationCurrency accounts."; null
                    }
                    else -> PreviewRow(index, t, classifyImport(t, existing))
                }
            }
        }
        currencyRejected = rejected
        if (rows.isEmpty()) { error = "No rows match their account's currency. Choose accounts in the file's currency."; return }
        excluded = rows.filter { it.match.kind == ImportMatchKind.POSSIBLE_DUPLICATE }.map { it.index }.toSet()
        preview = rows
    }

    fun toggle(index: Int) { if (!saving) excluded = if (index in excluded) excluded - index else excluded + index }
    fun backToAccounts() { if (!saving) preview = null }

    suspend fun undo() {
        val batch = outcome?.batchId ?: return
        try { undone = repository.undoImportBatch(batch) } catch (_: Exception) { error = "Couldn't undo this import. Nothing was changed." }
    }

    fun assign(key: ImportAccountKey, account: Long) {
        if (!saving) { mapping = mapping + (key to account); error = null }
    }

    suspend fun cancelImport() { importJob?.cancelAndJoin() }

    fun import() {
        val rows = preview ?: return
        if (saving || importedCount != null) return
        saving = true
        processedRows = 0
        error = null
        importJob = viewModelScope.launch {
            try {
                val insert = rows.filter { it.match.kind == ImportMatchKind.NEW || (it.match.kind == ImportMatchKind.POSSIBLE_DUPLICATE && it.index !in excluded) }
                val enrich = rows.filter { it.index !in excluded }.mapNotNull { r -> r.enrichment?.let { r.match.existing!!.id to it } }.toMap()
                val result = repository.importBatch(insert.map { it.transaction }, enrich, insert.map { entries[it.index].tags }) { processed ->
                    withContext(Dispatchers.Main.immediate) { processedRows = processed }
                }
                outcome = result
                importedCount = result.inserted
            } catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { error = "No rows were added. ${e.message ?: "Check the accounts and try again."}" }
            catch (_: Exception) { error = "Couldn't import transactions. No rows were added. Try again." }
            finally { saving = false }
        }
    }
}
