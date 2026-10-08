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
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository

/** Keeps the selected file, choices and atomic import alive across Activity recreation. */
internal class TransactionImportModel(private val repository: TransactionRepository, ledger: LedgerRepository) : ViewModel() {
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

    fun fileError(message: String) {
        if (!saving) { clearFile(); error = message }
    }

    private fun clearFile() {
        entries = emptyList()
        mapping = emptyMap()
        processedRows = 0
        importedCount = null
        error = null
    }

    suspend fun readCsv(csv: String) {
        if (saving) return
        clearFile()
        try {
            val decoded = withContext(Dispatchers.Default) { TransactionCsv.decodeEntries(csv) }
            if (decoded.isEmpty()) { error = "This CSV has no transactions. Choose another file."; return }
            entries = decoded
        } catch (e: IllegalArgumentException) { error = e.message ?: "Invalid transaction CSV. Choose another file." }
    }

    fun assign(key: ImportAccountKey, account: Long) {
        if (!saving) { mapping = mapping + (key to account); error = null }
    }

    suspend fun cancelImport() { importJob?.cancelAndJoin() }

    fun import(assignments: Map<ImportAccountKey, Long?>) {
        if (saving || importedCount != null || entries.isEmpty()) return
        saving = true
        processedRows = 0
        error = null
        importJob = viewModelScope.launch {
            try {
                val rows = entries.map { entry -> entry.transaction.copy(
                    accountId = requireNotNull(assignments[importAccountKey(entry, false)]),
                    toAccountId = if (entry.transaction.type == TransactionType.TRANSFER)
                        requireNotNull(assignments[importAccountKey(entry, true)]) else null,
                ) }
                importedCount = repository.importTransactions(rows) { processed ->
                    withContext(Dispatchers.Main.immediate) { processedRows = processed }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: IllegalArgumentException) { error = "No rows were added. ${e.message ?: "Check the accounts and try again."}" }
            catch (_: Exception) { error = "Couldn't import transactions. No rows were added. Please try again." }
            finally { saving = false }
        }
    }
}
