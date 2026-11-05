package ph.notifly.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import androidx.room.useWriterConnection
import androidx.room.Transactor.SQLiteTransactionType
import ph.notifly.data.local.AppDatabase
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.data.local.TransactionDao
import ph.notifly.data.local.BillDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.data.local.encodeIdentifiers
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.repository.TransactionRepository

class TransactionRepositoryImpl(
    private val dao: TransactionDao,
    private val ledger: LedgerRepository? = null,
    private val bills: BillDao? = null,
    private val database: AppDatabase? = null,
) : TransactionRepository {

    override fun observeAll(): Flow<List<Transaction>> =
        dao.observeAll().onStart { ledger?.initialize() }.map { entities -> entities.map { it.toDomain() } }

    override fun observeByStatus(status: TransactionStatus): Flow<List<Transaction>> =
        dao.observeByStatus(status.name).onStart { ledger?.initialize() }.map { entities -> entities.map { it.toDomain() } }

    override fun observeConfirmedSince(since: kotlin.time.Instant, limit: Int): Flow<List<Transaction>> =
        dao.observeConfirmedSince(since.toEpochMilliseconds(), limit).onStart { ledger?.initialize() }.map { entities -> entities.map { it.toDomain() } }

    override suspend fun byId(id: Long): Transaction? { ledger?.initialize(); return dao.byId(id)?.toDomain() }

    /**
     * Saves a PHP transaction and applies the corresponding local sync-queue update.
     *
     * @throws IllegalArgumentException if [transaction] uses another currency.
     */
    override suspend fun upsert(transaction: Transaction): Long {
        ledger?.initialize()
        require(transaction.currency == "PHP") { "Only PHP transactions are supported" }
        return dao.saveLocally(transaction.toEntity())
    }

    override suspend fun split(expected: Transaction, minor: Long): Long {
        ledger?.initialize()
        return dao.splitLocally(expected, minor)
    }

    /**
     * Reverses linked bill settlements when a bill DAO is available, then deletes the transaction locally.
     * Confirmed transactions queue a sync deletion. Storage failures propagate; bill updates may already
     * be committed if transaction deletion fails.
     */
    override suspend fun delete(id: Long) {
        if (database == null || bills == null) {
            dao.deleteLocally(id)
            return
        }
        database.useWriterConnection { connection ->
            connection.withTransaction(SQLiteTransactionType.IMMEDIATE) {
                bills.transactionDeleted(id)
                dao.deleteLocally(id)
            }
        }
    }

    override suspend fun <T> atomically(block: suspend () -> T): T {
        ledger?.initialize()
        if (database == null) return block()
        return database.useWriterConnection { connection -> connection.withTransaction(SQLiteTransactionType.IMMEDIATE) { block() } }
    }

    override suspend fun resolveDuplicates(keepId: Long, candidateIds: Set<Long>): Long {
        // Deletions must share the writer transaction, including bill/debt link cleanup and sync operations.
        checkNotNull(database) { "Resolving duplicates requires the shared database." }
        return atomically {
            require(keepId in candidateIds && candidateIds.isNotEmpty()) { "Choose a transaction from this group." }
            val kept = requireNotNull(dao.byId(keepId)) { "This group changed. Reopen it and choose again." }
            val group = dao.duplicateGroupFor(kept)
            val currentIds = group.map { it.id }.toSet()
            if (currentIds == setOf(keepId) && kept.status == "CONFIRMED" &&
                candidateIds.filter { it != keepId }.none { dao.byId(it) != null }) return@atomically keepId
            require(currentIds == candidateIds && group.any { it.status == "DUPLICATE" }) {
                "This group changed. Reopen it and choose again."
            }
            // Validate the retained record before removing anything; deletion still uses the normal repository path.
            dao.validated(kept.copy(status = "CONFIRMED"))
            group.filter { it.id != keepId }.forEach { delete(it.id) }
            dao.retainDuplicate(kept.copy(identifiers = encodeIdentifiers(group.flatMap { it.toDomain().identifiers.orEmpty() }.distinct())))
        }
    }

    override suspend fun importTransactions(transactions: List<Transaction>, onProgress: suspend (Int) -> Unit): Int {
        ledger?.initialize(); return dao.importDrafts(transactions.map { it.toEntity() }, onProgress)
    }

    override fun observeConfirmedNetMinor(): Flow<Long> =
        dao.observeConfirmedNetMinor()
}
