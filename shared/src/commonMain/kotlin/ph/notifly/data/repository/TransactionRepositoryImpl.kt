package ph.notifly.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.room.useWriterConnection
import androidx.room.Transactor.SQLiteTransactionType
import ph.notifly.data.local.AppDatabase
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.data.local.PurchaseShareEntity
import ph.notifly.data.local.PendingChangeEntity
import ph.notifly.data.local.PurchaseLineEntity
import ph.notifly.data.local.TransactionTagEntity
import ph.notifly.domain.model.SplitLine
import ph.notifly.data.local.TransactionDao
import ph.notifly.data.local.BillDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.data.local.encodeIdentifiers
import ph.notifly.domain.model.Debt
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtKind
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.domain.repository.ImportBatchInfo
import ph.notifly.domain.repository.ImportOutcome
import ph.notifly.domain.repository.ImportUndo
import ph.notifly.domain.model.ColumnMapping
import ph.notifly.domain.model.MappedDateFormat
import ph.notifly.domain.model.NotificationIdentifier
import ph.notifly.data.local.CsvColumnMappingEntity
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

class TransactionRepositoryImpl(
    private val dao: TransactionDao,
    private val ledger: LedgerRepository? = null,
    private val bills: BillDao? = null,
    private val database: AppDatabase? = null,
) : TransactionRepository {

    override fun observePurchaseRefunds() = dao.observePurchaseRefunds().map { rows -> rows.map { it.toDomain() } }
    override fun observePurchaseShares() = dao.observePurchaseShares().map { rows -> rows.map { it.toDomain() } }
    override fun observeMissionExclusions() = dao.observeMissionExclusions().map { rows -> rows.map { it.toDomain() } }
    override fun observePurchaseAnchors() = dao.observePurchaseLines().map { rows -> rows.associate { it.transactionId to it.anchorId } }
    override suspend fun linkPurchaseRefund(purchaseId: Long, refundTransactionId: Long, personalMinor: Long, friendMinor: Long) =
        dao.linkPurchaseRefund(purchaseId, refundTransactionId, personalMinor, friendMinor)
    override suspend fun unlinkPurchaseRefund(refundTransactionId: Long) = dao.removeRefund(refundTransactionId)
    override fun observeTags() = dao.observeTags().map { rows -> rows.map { it.toDomain() } }
    override fun observeTransactionTags() = dao.observeTransactionTags().map { rows ->
        rows.groupBy({ it.transactionId }, { it.tagId }).mapValues { it.value.toSet() } }
    override suspend fun createTag(name: String) = dao.createTag(name)
    override suspend fun renameTag(id: Long, name: String) = dao.renameTag(id, name)
    override suspend fun deleteTag(id: Long) = dao.deleteTag(id)
    override suspend fun setTransactionTags(transactionId: Long, tagIds: Set<Long>) = dao.setTransactionTags(transactionId, tagIds)
    override suspend fun changeTag(transactionIds: Collection<Long>, tagId: Long, attach: Boolean) = dao.changeTag(transactionIds, tagId, attach)
    override suspend fun setMissionExcluded(todoId: Long, transactionId: Long, excluded: Boolean) = dao.setMissionExcluded(todoId, transactionId, excluded)
    override suspend fun sharePurchase(purchaseId: Long, debt: Debt): Long = atomically {
        debt.validate()
        val purchase = requireNotNull(dao.byId(purchaseId)) { "Purchase no longer exists." }
        require(dao.sharedPaymentLinks(purchaseId) == 0) { "A shared-debt return cannot be used as a purchase." }
        require(purchase.currency == "PHP") { "Shared expenses and refunds are available for peso purchases only." }
        require(purchase.type == "EXPENSE" && purchase.status == "CONFIRMED") { "Choose a confirmed purchase." }
        require(debt.id == 0L && debt.direction == DebtDirection.OWED_TO_ME && debt.kind == DebtKind.OPEN && debt.disbursementTransactionId == null && debt.paidBeforeMinor == 0L && debt.principalMinor == debt.totalPayableMinor && debt.feeMinor == 0L) { "Enter a new shared expense debt." }
        require(dao.shareForPurchase(purchaseId) == null) { "This purchase is already shared." }
        val personalRefunds = dao.refundsForPurchase(purchaseId).fold(purchase.amountMinor) { remaining, refund -> remaining - refund.personalMinor }
        require(debt.principalMinor <= personalRefunds) { "Share exceeds the remaining purchase." }
        val db = requireNotNull(database) { "Sharing requires the shared database." }
        val id = db.debtDao().save(debt.toEntity())
        dao.insertShare(PurchaseShareEntity(purchaseId, id, debt.principalMinor))
        id
    }

    override fun observeAll(): Flow<List<Transaction>> =
        dao.observeAll().onStart { ledger?.initialize() }.map { entities -> entities.map { it.toDomain() } }

    override fun observeByStatus(status: TransactionStatus): Flow<List<Transaction>> =
        dao.observeByStatus(status.name).onStart { ledger?.initialize() }.map { entities -> entities.map { it.toDomain() } }

    override fun observeConfirmedSince(since: kotlin.time.Instant, limit: Int): Flow<List<Transaction>> =
        dao.observeConfirmedSince(since.toEpochMilliseconds(), limit).onStart { ledger?.initialize() }.map { entities -> entities.map { it.toDomain() } }

    override suspend fun byId(id: Long): Transaction? { ledger?.initialize(); return dao.byId(id)?.toDomain() }

    override suspend fun captureActionCandidate(captureId: Long): Transaction? {
        ledger?.initialize()
        return dao.captureCandidate(captureId)?.toDomain()
    }

    override suspend fun captureActionCurrent(captureId: Long): Transaction? {
        ledger?.initialize()
        return dao.byCaptureId(captureId).singleOrNull()?.toDomain()
    }

    override suspend fun confirmCapture(expected: Transaction): Transaction? {
        ledger?.initialize()
        return dao.confirmCapture(expected.toEntity())?.toDomain()
    }

    override suspend fun undoCapture(expectedConfirmed: Transaction): Boolean {
        ledger?.initialize()
        return dao.undoCapture(expectedConfirmed.toEntity())
    }

    /**
     * Saves a transaction in a supported currency and applies the corresponding local sync-queue update.
     * The ledger refuses a currency that differs from its account's.
     *
     * @throws IllegalArgumentException if [transaction] uses an unsupported currency.
     */
    override suspend fun upsert(transaction: Transaction): Long {
        ledger?.initialize()
        require(ph.notifly.domain.model.Currencies.isSupported(transaction.currency)) { "Unsupported currency ${transaction.currency}" }
        return dao.saveLocally(transaction.toEntity())
    }

    override suspend fun restoreReview(previous: Transaction) {
        ledger?.initialize()
        require(previous.status == TransactionStatus.NEEDS_REVIEW)
        dao.saveLocally(previous.toEntity(), restoring = true)
    }

    override suspend fun splitGroup(id: Long): List<Transaction> { ledger?.initialize(); return dao.purchaseGroup(id).map { it.toDomain() } }

    override suspend fun duplicateGroupOf(id: Long): List<Transaction> {
        ledger?.initialize()
        val row = dao.byId(id) ?: return emptyList()
        return dao.duplicateGroupFor(row).map { it.toDomain() }.sortedBy { it.id }
    }

    override suspend fun allocate(expected: List<Transaction>, lines: List<SplitLine>): List<Long> {
        ledger?.initialize()
        return dao.allocateLocally(expected, lines)
    }

    /**
     * Reverses linked bill settlements when a bill DAO is available, then deletes the transaction locally.
     * Confirmed transactions queue a sync deletion. With the shared database, all effects commit together.
     */
    override suspend fun delete(id: Long) {
        if (database == null) {
            dao.deleteLocally(id)
            return
        }
        database.useWriterConnection { connection ->
            connection.withTransaction(SQLiteTransactionType.IMMEDIATE) {
                val billDao = bills ?: database.billDao()
                // Deleting one line of a split purchase deletes them all, so every line's links go with it.
                dao.purchaseGroup(id).map { it.id }.ifEmpty { listOf(id) }.forEach { billDao.transactionDeleted(it) }
                dao.deleteLocally(id)
            }
        }
    }

    override suspend fun deleteRecoverably(expected: List<Transaction>): suspend () -> Unit {
        val db = requireNotNull(database) { "Undo is unavailable in this transaction store." }
        val billDao = bills ?: db.billDao()
        val debtDao = db.debtDao()
        val planner = db.plannerDao()
        val selection = expected.distinctBy { it.id }
        require(selection.all { it.id > 0 }) {
            "Drafts can't be deleted here. Open them individually."
        }
        require(expected.groupBy { it.id }.values.all { group -> group.all { it == group.first() } }) {
            "The selection changed. Select the transactions again."
        }
        if (selection.isEmpty()) return {}
        return atomically {
            val picked = selection.map { item ->
                val row = requireNotNull(dao.byId(item.id)) { "The selection changed. Select the transactions again." }
                require(row.toDomain() == item) { "The selection changed. Select the transactions again." }
                row
            }
            // Deleting one line of a split purchase deletes them all; Undo restores the whole purchase.
            val rows = picked.flatMap { dao.purchaseGroup(it.id) }.distinctBy { it.id }
            val memberships = rows.mapNotNull { row -> dao.anchorOf(row.id)?.let { PurchaseLineEntity(row.id, it) } }
            val exclusions = rows.flatMap { dao.exclusionsForTransaction(it.id) }
            val tagLinks = rows.flatMap { row -> dao.tagIdsFor(row.id).map { TransactionTagEntity(row.id, it) } }
            val billPayments = rows.flatMap { billDao.paymentsForTransaction(it.id) }
            val debtPayments = rows.flatMap { debtDao.paymentsForTransaction(it.id) }
            val disbursements = rows.flatMap { debtDao.disbursementsFor(it.id) }
            val billIds = billPayments.map { it.billId }.distinct()
            val debtIds = (debtPayments.map { it.debtId } + disbursements.map { it.id }).distinct()
            val billsBefore = billIds.associateWith { requireNotNull(billDao.byId(it)) }
            val debtsBefore = debtIds.associateWith { requireNotNull(debtDao.byId(it)) }
            val accounts = rows.flatMap { listOfNotNull(it.accountId, it.toAccountId) }.distinct()
                .associateWith { requireNotNull(dao.accountById(it)) }
            val categories = rows.mapNotNull { it.categoryId }.distinct()
                .associateWith { requireNotNull(dao.categoryById(it)) }
            val missions = (rows.mapNotNull { it.todoId } + exclusions.map { it.todoId }).distinct().associateWith {
                planner.todo(it)
            }
            rows.forEach { delete(it.id) }
            val billsAfter = billIds.associateWith { billDao.byId(it) }
            val billPaymentsAfter = billIds.associateWith { billDao.paymentsFor(it).sortedBy { payment -> payment.id } }
            val debtsAfter = debtIds.associateWith { debtDao.byId(it) }
            val debtPaymentsAfter = debtIds.associateWith { debtDao.paymentsForDebt(it) }
            val referenceGroupsAfter = rows.associate { row ->
                row.id to dao.duplicateGroupFor(row).filter { it.id != row.id }.sortedBy { it.id }
            }
            val mutex = Mutex()
            var restored = false
            suspend {
              mutex.withLock {
                require(!restored) { "These transactions have already been restored." }
                atomically {
                    val conflict = "Couldn't restore transactions because related data changed. Review the transactions and try again."
                    require(rows.all { dao.byId(it.id) == null }) { conflict }
                    require(billIds.all { billDao.byId(it) == billsAfter[it] && billDao.paymentsFor(it).sortedBy { p -> p.id } == billPaymentsAfter[it] }) { conflict }
                    require(debtIds.all { debtDao.byId(it) == debtsAfter[it] && debtDao.paymentsForDebt(it) == debtPaymentsAfter[it] }) { conflict }
                    require(missions.all { (id, mission) -> planner.todo(id) == mission }) { conflict }
                    require(accounts.all { (id, account) -> dao.accountById(id) == account } &&
                        categories.all { (id, category) -> dao.categoryById(id) == category }) { conflict }
                    require(rows.all { billDao.paymentsForTransaction(it.id).isEmpty() &&
                        debtDao.paymentsForTransaction(it.id).isEmpty() && debtDao.disbursementsFor(it.id).isEmpty() }) { conflict }
                    require(billPayments.all { billDao.paymentById(it.id) == null } && debtPayments.all { debtDao.paymentById(it.id) == null }) { conflict }
                    rows.forEach { row ->
                        require(dao.duplicateGroupFor(row).filter { it.id != row.id }.sortedBy { it.id } == referenceGroupsAfter[row.id]) { conflict }
                        val valid = try { dao.validated(row, importing = true, restoring = true) }
                            catch (_: IllegalArgumentException) { throw IllegalArgumentException(conflict) }
                        require(valid == row) { conflict }
                    }
                    rows.forEach { row ->
                        dao.insertExact(row)
                        if (row.status == "CONFIRMED") dao.enqueue(PendingChangeEntity(transactionId = row.id, operation = "UPSERT"))
                    }
                    dao.insertPurchaseLines(memberships)
                    exclusions.forEach { dao.insertExclusion(it) }
                    // A tag deleted since stays deleted; a renamed one keeps its links.
                    dao.insertTransactionTags(tagLinks.filter { dao.tagById(it.tagId) != null })
                    billPayments.forEach { billDao.insertPayment(it) }
                    billsBefore.values.forEach { billDao.upsert(it) }
                    debtPayments.forEach { debtDao.insertPayment(it) }
                    debtsBefore.values.forEach { debtDao.upsert(it) }
                }
                restored = true
              }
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
            // Tags on the discarded copies move to the kept one, so resolving never loses a tag.
            val tagIds = group.flatMap { dao.tagIdsFor(it.id) }.toSet()
            group.filter { it.id != keepId }.forEach { delete(it.id) }
            dao.retainDuplicate(kept.copy(identifiers = encodeIdentifiers(group.flatMap { it.toDomain().identifiers.orEmpty() }.distinct())))
                .also { dao.insertTransactionTags(tagIds.map { tagId -> TransactionTagEntity(keepId, tagId) }) }
        }
    }

    override suspend fun importTransactions(transactions: List<Transaction>, onProgress: suspend (Int) -> Unit): Int {
        ledger?.initialize(); return dao.importDrafts(transactions.map { it.toEntity() }, onProgress)
    }

    override suspend fun importBatch(rows: List<Transaction>, enrich: Map<Long, List<NotificationIdentifier>>, tags: List<List<String>>,
                                     onProgress: suspend (Int) -> Unit): ImportOutcome {
        ledger?.initialize()
        val (id, inserted, enriched) = dao.importBatch(rows.map { it.toEntity() }, enrich, kotlin.time.Clock.System.now().toEpochMilliseconds(), onProgress, tags)
        return ImportOutcome(id, inserted, enriched)
    }

    override suspend fun undoImportBatch(batchId: Long): ImportUndo = dao.undoImportBatch(batchId).let { (removed, kept) -> ImportUndo(removed, kept) }

    @kotlin.OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun observeLatestImportBatch(): Flow<ImportBatchInfo?> = dao.observeLatestImportBatch().flatMapLatest { batch ->
        if (batch == null) flowOf(null) else dao.observeImportBatchRows(batch.id).map { ImportBatchInfo(batch.id, batch.importedAtMillis, it) }
    }

    override fun observeColumnMappings(): Flow<List<ColumnMapping>> = dao.observeColumnMappings().map { rows ->
        rows.map { ColumnMapping(it.name, it.dateColumn, it.descriptionColumn, it.amountColumn, it.debitColumn, it.creditColumn, it.referenceColumn,
            runCatching { MappedDateFormat.valueOf(it.dateFormat) }.getOrDefault(MappedDateFormat.ISO)) }
    }

    override suspend fun saveColumnMapping(mapping: ColumnMapping) {
        require(mapping.name.isNotBlank() && mapping.isComplete()) { "Name the mapping and choose its date, description and amount columns." }
        dao.putColumnMapping(CsvColumnMappingEntity(mapping.name.trim(), mapping.date, mapping.description, mapping.amount, mapping.debit,
            mapping.credit, mapping.reference, mapping.dateFormat.name))
    }

    override suspend fun deleteColumnMapping(name: String) = dao.deleteColumnMapping(name)

    override fun observeConfirmedNetMinor(): Flow<Long> =
        dao.observeConfirmedNetMinor()
}
