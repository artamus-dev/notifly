package ph.notifly.data.local

import androidx.room.Transactor.SQLiteTransactionType
import androidx.room.useWriterConnection
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.SyncReviewRepository
import ph.notifly.domain.repository.TransactionRepository

/** A server row as received. [content] is null for a deleted row, and for one with a [problem]. */
data class RemoteRow(
    val syncId: String,
    val revision: Long,
    val deleted: Boolean,
    val content: SyncContent?,
    val problem: String? = null,
    /** This device's change ID when this device made the revision. */
    val ownChangeId: Long? = null,
    /** This device's transaction ID when it first uploaded the row before two-way sync. */
    val ownTransactionId: Long? = null,
)

/** [content] is null for a deletion. [accounts] is null when the server does not accept account names. */
data class OutgoingChange(val changeId: Long, val syncId: String, val baseRevision: Long, val content: SyncContent?,
                          val accounts: SyncAccountNames? = null)

sealed interface OutgoingResult {
    data class Applied(val revision: Long) : OutgoingResult
    data class Conflict(val current: RemoteRow) : OutgoingResult
    data object UnknownBase : OutgoingResult
}

/** The server is not the one this ledger last synced with, or was restored from a backup. */
class ServerHistoryChanged : IllegalArgumentException(
    "The server was replaced or restored from a backup, so sync stopped. Disconnect and pair again to compare both ledgers.")

/**
 * Two-way sync bookkeeping. Rows from the server are only ever stored as versions awaiting a decision; the ledger
 * changes through the ordinary save and delete paths once the person decides (ADR 0017).
 */
@OptIn(ExperimentalUuidApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SyncLedger(private val database: AppDatabase, private val transactions: TransactionRepository) : SyncReviewRepository {
    private val sync = database.syncDao()
    private val dao = database.transactionDao()

    private suspend fun <T> atomically(block: suspend () -> T): T =
        database.useWriterConnection { it.withTransaction(SQLiteTransactionType.IMMEDIATE) { block() } }

    /** Forgets what was agreed with an earlier server or pairing; sync IDs stay. Call inside a transaction. */
    suspend fun beginPairing(serverId: String) {
        sync.removeUnlinked(declined = sync.state().serverId != serverId)
        sync.forgetAgreements()
        sync.saveState(SyncStateEntity(serverId = serverId))
    }

    /** Hides the first-sync approval. Versions already received can still be decided on this phone. */
    suspend fun endPairing() = atomically { sync.saveState(sync.state().copy(comparing = true, compared = false)) }

    /** Names the server of a pairing older than two-way sync, so pairing with it again keeps what was ignored. */
    suspend fun connected(serverId: String) = atomically {
        sync.state().let { if (it.serverId == null) sync.saveState(it.copy(serverId = serverId)) }
    }

    suspend fun cursor(): Long = sync.state().cursor

    suspend fun awaitsApproval(): Boolean = sync.state().comparing

    /** Stores one page and its cursor together, so a process death repeats the page instead of skipping it. */
    suspend fun receive(after: Long, rows: List<RemoteRow>, headRevision: Long, last: Boolean) = atomically {
        val state = sync.state()
        require(state.cursor == after) { "Another sync is running. Try again." }
        if (headRevision < after) throw ServerHistoryChanged()
        var cursor = after
        rows.forEach { row ->
            require(row.revision in cursor + 1..headRevision) { "The server sent changes out of order. Nothing was changed." }
            cursor = row.revision
            store(row, state.ownChangeFloor, state.comparing)
        }
        require(last || cursor > after) { "The server sent an empty page. Nothing was changed." }
        sync.saveState(state.copy(cursor = cursor, compared = state.compared || last))
        // With nothing to add to or delete from the server and nothing to match, there is no merge to approve.
        if (last && state.comparing && preview().let { it.uploads == 0 && it.deletions == 0 && it.matches == 0 }) {
            sync.saveState(sync.state().copy(comparing = false))
        }
    }

    private suspend fun store(row: RemoteRow, floor: Long, comparing: Boolean = false) {
        val record = sync.bySyncId(row.syncId) ?: SyncRecordEntity(syncId = row.syncId,
            transactionId = row.ownTransactionId?.takeIf { sync.byTransaction(it) == null }).let { it.copy(id = sync.insert(it)) }
        if (row.revision < maxOf(record.baseRevision, record.remoteRevision ?: 0)) throw ServerHistoryChanged()
        if (row.revision == record.remoteRevision) return
        if (row.revision == record.baseRevision) {
            // A restore queues rows again; one the server already has needs no upload. Outside a comparison the queued
            // change is newer than this revision, and may be an account move that the content does not show.
            if (comparing && record.state == SyncRecordEntity.SETTLED && row.problem == null) settle(record.waiting(row.revision, row.content))
            return
        }
        if (record.state == SyncRecordEntity.DECLINED) return sync.update(record.settled(row.revision, SyncRecordEntity.DECLINED))

        val mine = mine(record)
        val pending = record.transactionId?.let { sync.pendingFor(it) }
        // Our own change coming back after a lost reply is an acknowledgement, not somebody else's edit.
        if (row.ownChangeId != null && row.ownChangeId > floor && (mine != null || pending != null)) {
            sync.update(record.settled(row.revision))
            if (pending?.id == row.ownChangeId) dao.acknowledge(pending.id)
            return
        }
        if (row.problem != null) return sync.update(record.settled(record.baseRevision, SyncRecordEntity.INVALID)
            .copy(remoteRevision = row.revision, reason = row.problem))
        val waiting = record.waiting(row.revision, row.content)
        if (agrees(waiting, mine)) settle(waiting, keepQueued = !comparing)
        else sync.update(if (pending == null && record.transactionId?.let { dao.byId(it) } == null) waiting.copy(transactionId = null) else waiting)
    }

    private suspend fun mine(record: SyncRecordEntity) = record.transactionId?.let { dao.byId(it) }?.syncContent()

    private fun agrees(record: SyncRecordEntity, mine: SyncContent?): Boolean =
        if (record.remoteDeleted) mine == null else mine != null && record.content()?.sameAs(mine) == true

    /**
     * Accepts the waiting revision as the new base, and drops the queued upload if it would only echo it. [keepQueued] sends a
     * queued row anyway, because it may carry an account move that the compared content does not show. It gets a new change ID,
     * because the server answers one it already applied with the revision from back then.
     */
    private suspend fun settle(record: SyncRecordEntity, keepQueued: Boolean = false) {
        val revision = requireNotNull(record.remoteRevision)
        if (agrees(record, mine(record))) record.transactionId?.let { sync.pendingFor(it) }?.let {
            if (keepQueued && !record.remoteDeleted) dao.enqueue(it.copy(id = 0)) else dao.acknowledge(it.id)
        }
        sync.update(record.settled(revision))
    }

    /** Clears versions that local changes have since caught up with. */
    private suspend fun settleAgreed(keepQueued: (transactionId: Long) -> Boolean = { false }) = sync.waiting().filter { it.state == SyncRecordEntity.WAITING && it.transactionId != null }
        .forEach { if (agrees(it, mine(it))) settle(it, keepQueued(it.transactionId!!)) }

    /** The next changes to upload; empty while a merge awaits approval. Rows with an undecided server version wait. */
    suspend fun outgoing(limit: Int, accountNames: Boolean = false, skip: (PendingChangeEntity, TransactionEntity?) -> Boolean): List<OutgoingChange> = atomically {
        if (sync.state().comparing) return@atomically emptyList()
        settleAgreed { true }
        val result = mutableListOf<OutgoingChange>()
        for (change in dao.pendingChanges()) {
            if (result.size == limit) break
            val record = sync.byTransaction(change.transactionId)
            if (record?.blocksUpload == true) continue
            val row = dao.byId(change.transactionId)
            val content = row?.takeIf { change.operation == "UPSERT" }?.syncContent()
            // The feed was read first, so a base of 0 means the server never had this transaction.
            if (content == null && (record == null || record.baseRevision == 0L)) { dao.acknowledge(change.id); continue }
            if (skip(change, row)) continue
            val known = record ?: SyncRecordEntity(syncId = Uuid.random().toString(), transactionId = change.transactionId)
                .let { it.copy(id = sync.insert(it)) }
            result += OutgoingChange(change.id, known.syncId, known.baseRevision, content,
                row?.takeIf { accountNames && content != null }?.let { dao.syncAccountNames(it) })
        }
        result
    }

    suspend fun delivered(results: List<Pair<OutgoingChange, OutgoingResult>>) = atomically {
        val floor = sync.state().ownChangeFloor
        results.forEach { (change, result) ->
            when (result) {
                is OutgoingResult.Applied -> {
                    val record = requireNotNull(sync.bySyncId(change.syncId))
                    require(result.revision > change.baseRevision) { "Invalid sync acknowledgement. Pending changes were kept." }
                    if (result.revision > record.baseRevision) sync.update(record.settled(result.revision))
                    // An edit made during the upload has a newer change ID and stays queued.
                    dao.acknowledge(change.changeId)
                }
                is OutgoingResult.Conflict -> {
                    require(result.current.syncId == change.syncId && result.current.revision != change.baseRevision) {
                        "Invalid sync acknowledgement. Pending changes were kept." }
                    store(result.current, floor)
                }
                OutgoingResult.UnknownBase -> throw ServerHistoryChanged()
            }
        }
    }

    override fun observeItems(): Flow<List<SyncReviewItem>> = sync.observeWaiting().distinctUntilChanged().flatMapLatest { records ->
        if (records.isEmpty()) flowOf(emptyList())
        else combine(dao.observeAll(), dao.observePendingChanges()) { rows, pending -> items(records, rows, pending) }
    }.distinctUntilChanged()

    private fun items(records: List<SyncRecordEntity>, rows: List<TransactionEntity>, pending: List<PendingChangeEntity>): List<SyncReviewItem> {
        val byId = rows.associateBy { it.id }
        val queued = pending.map { it.transactionId }.toSet()
        val zone = TimeZone.currentSystemDefault()
        fun day(millis: Long) = Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).date
        val looksLike by lazy { rows.filter { it.status == "CONFIRMED" && it.currency == "PHP" }
            .associateBy({ Triple(it.amountMinor, it.type, day(it.occurredAtMillis)) }, { it.title }) }
        return records.mapNotNull { record ->
            val mine = record.transactionId?.let { byId[it] }?.takeIf { it.syncContent() != null }
            val changedHere = record.transactionId in queued
            val theirs = record.content()
            val kind = when {
                record.state == SyncRecordEntity.INVALID -> SyncReviewKind.INVALID
                record.remoteDeleted -> if (mine == null) return@mapNotNull null
                    else if (changedHere) SyncReviewKind.CHANGED_HERE_DELETED_THERE else SyncReviewKind.DELETED
                mine != null -> if (theirs!!.sameAs(mine.syncContent()!!)) return@mapNotNull null
                    else if (changedHere) SyncReviewKind.BOTH_CHANGED else SyncReviewKind.CHANGED
                else -> if (changedHere) SyncReviewKind.DELETED_HERE_CHANGED_THERE else SyncReviewKind.NEW
            }
            SyncReviewItem(record.id, requireNotNull(record.remoteRevision), kind, theirs, mine?.toDomain(),
                theirs?.takeIf { kind == SyncReviewKind.NEW }?.let { looksLike[Triple(it.amountMinor, it.type.name, day(it.occurredAtMillis))] }, record.reason)
        }
    }

    override fun observeMerge(): Flow<MergePreview?> = sync.observeState().distinctUntilChanged().flatMapLatest { state ->
        if (state == null || !state.comparing || !state.compared) flowOf(null)
        else combine(dao.observeAll(), dao.observePendingChanges(), sync.observeWaiting()) { _, _, _ -> }.map { atomically { preview() } }
    }.distinctUntilChanged()

    private suspend fun preview(): MergePreview {
        val rows = dao.all()
        val pending = dao.pendingChanges()
        val records = sync.records()
        val blocked = records.filter { it.blocksUpload }.mapNotNull { it.transactionId }.toSet()
        val items = items(sync.waiting(), rows, pending)
        val matches = matches(rows, records)
        val queued = pending.filter { it.operation == "UPSERT" }.map { it.transactionId }.toSet()
        val matched = matches.map { it.second.id }.toSet()
        val waiting = rows.filter { it.id in queued && it.id !in blocked }
        val incoming = items.count { it.kind == SyncReviewKind.NEW }
        val uploadable = waiting.filter { it.syncContent() != null }.map { it.id }.toSet()
        val agreed = records.filter { it.baseRevision > 0 && !it.blocksUpload }.mapNotNull { it.transactionId }.toSet()
        val deletions = pending.map { it.transactionId }.distinct().count { it in agreed && it !in uploadable }
        fun outcome(uploading: List<TransactionEntity>, incoming: Int, separate: MergePreview?): MergePreview {
            val uploads = uploading.mapNotNull { it.syncContent() }
            fun total(type: TransactionType) = uploads.filter { it.type == type }.fold(0L as Long?) { sum, row ->
                sum?.takeIf { it <= Long.MAX_VALUE - row.amountMinor }?.plus(row.amountMinor) }
            return MergePreview(uploads.size, uploads.minOfOrNull { it.occurredAtMillis }, uploads.maxOfOrNull { it.occurredAtMillis },
                total(TransactionType.INCOME), total(TransactionType.EXPENSE), incoming, matches.size,
                items.count { it.kind != SyncReviewKind.NEW }, separate, deletions)
        }
        return outcome(waiting.filter { it.id !in matched }, incoming - matches.size,
            if (matches.isEmpty()) null else outcome(waiting, incoming, null))
    }

    /** Pairs each unknown server row with at most one identical local row the server has never seen. */
    private fun matches(rows: List<TransactionEntity>, records: List<SyncRecordEntity>): List<Pair<SyncRecordEntity, TransactionEntity>> {
        val linked = records.filter { it.transactionId != null }.associateBy { it.transactionId }
        val unknown = rows.filter { row -> linked[row.id].let { it == null || it.baseRevision == 0L && it.remoteRevision == null } }
            .mapNotNull { row -> row.syncContent()?.let { it.normalized() to row } }.groupBy({ it.first }, { it.second }).mapValues { it.value.toMutableList() }
        return records.filter { it.state == SyncRecordEntity.WAITING && it.transactionId == null && !it.remoteDeleted }.mapNotNull { record ->
            unknown[record.content()!!.normalized()]?.removeFirstOrNull()?.let { record to it }
        }
    }

    override suspend fun approveMerge(expected: MergePreview, linkMatches: Boolean) = atomically {
        require(preview() == expected) { "Something changed. Check the preview again." }
        if (linkMatches) matches(dao.all(), sync.records()).forEach { (record, row) ->
            sync.byTransaction(row.id)?.let { sync.remove(it.id) }
            settle(record.copy(transactionId = row.id))
        }
        sync.saveState(sync.state().copy(comparing = false))
    }

    private suspend fun current(item: SyncReviewItem): SyncRecordEntity {
        val record = sync.record(item.id)
        val now = record?.takeIf { it.blocksUpload }?.let { items(listOf(it), listOfNotNull(it.transactionId?.let { id -> dao.byId(id) }),
            listOfNotNull(it.transactionId?.let { id -> sync.pendingFor(id) })) }?.singleOrNull()
        require(record != null && now?.copy(possibleDuplicate = null) == item.copy(possibleDuplicate = null)) {
            "This transaction changed. Check it again." }
        return record
    }

    /** A copy moved back to review here would end up beside the one being added. */
    private suspend fun requireNoCopy(record: SyncRecordEntity, title: String) =
        require(record.transactionId?.let { dao.byId(it) } == null) { "This phone still has $title in review. Confirm or delete it there first." }

    override suspend fun accept(items: List<SyncReviewItem>, accountId: Long, toAccountId: Long?) = transactions.atomically {
        items.forEach { item ->
            val record = current(item)
            val theirs = requireNotNull(item.theirs?.takeIf { item.kind == SyncReviewKind.NEW }) { "Only new transactions can be added." }
            val transfer = theirs.type == TransactionType.TRANSFER
            require(!transfer || items.size == 1) { "Add transfers one at a time." }
            requireNoCopy(record, theirs.title)
            val id = dao.saveLocally(TransactionEntity(title = theirs.title, amountMinor = theirs.amountMinor, currency = theirs.currency,
                type = theirs.type.name, status = "CONFIRMED", category = theirs.category, occurredAtMillis = theirs.occurredAtMillis,
                createdAtMillis = kotlin.time.Clock.System.now().toEpochMilliseconds(), sourceApp = null, captureId = null, note = "",
                accountId = accountId, toAccountId = toAccountId.takeIf { transfer }, feeMinor = theirs.feeMinor), importing = true)
            settle(record.copy(transactionId = id))
        }
    }

    override suspend fun discard(items: List<SyncReviewItem>) = atomically {
        items.forEach { item ->
            val record = current(item)
            require(item.mine == null && item.kind in setOf(SyncReviewKind.NEW, SyncReviewKind.INVALID)) { "Only new transactions can be ignored." }
            sync.update(record.copy(transactionId = null).settled(item.revision, SyncRecordEntity.DECLINED))
        }
    }

    override suspend fun useTheirs(item: SyncReviewItem, toAccountId: Long?) = transactions.atomically {
        val record = current(item)
        when (item.kind) {
            SyncReviewKind.CHANGED, SyncReviewKind.BOTH_CHANGED -> {
                val theirs = requireNotNull(item.theirs)
                val row = requireNotNull(dao.byId(requireNotNull(item.mine).id))
                val transfer = theirs.type == TransactionType.TRANSFER
                // The lines of a split purchase share a title and date, so saving one line rewrites the others.
                if (theirs.title != row.title || theirs.occurredAtMillis != row.occurredAtMillis) {
                    require(dao.purchaseGroup(row.id).all { line ->
                        val waiting = sync.byTransaction(line.id)?.takeIf { it.state == SyncRecordEntity.WAITING }?.content()
                        waiting?.title == theirs.title && waiting.occurredAtMillis == theirs.occurredAtMillis
                    }) {
                        "This is one line of a split purchase, and the other lines did not get the same title and date. Make the change on this phone, or keep this phone's version."
                    }
                }
                // Saving queues every line it rewrites; only what was queued before may carry an account move.
                val queued = dao.pendingChanges().map { it.transactionId }.toSet()
                dao.saveLocally(row.copy(title = theirs.title, amountMinor = theirs.amountMinor, type = theirs.type.name,
                    category = theirs.category, occurredAtMillis = theirs.occurredAtMillis, feeMinor = theirs.feeMinor,
                    categoryId = row.categoryId.takeIf { row.type == theirs.type.name && row.category.trim() == theirs.category.trim() },
                    toAccountId = if (transfer) row.toAccountId ?: toAccountId else null), importing = true)
                settle(record, keepQueued = row.id in queued)
                settleAgreed(queued::contains)
            }
            SyncReviewKind.DELETED, SyncReviewKind.CHANGED_HERE_DELETED_THERE -> {
                val id = requireNotNull(item.mine).id
                // Deleting one line of a split purchase deletes them all, which must not reach lines the others still have.
                require(dao.purchaseGroup(id).all { sync.byTransaction(it.id)?.let { line -> line.state == SyncRecordEntity.WAITING && line.remoteDeleted } == true }) {
                    "This is one line of a split purchase, and the other device kept the rest. Change it with Edit split, or keep this phone's version."
                }
                transactions.delete(id)
                settleAgreed()
            }
            SyncReviewKind.DELETED_HERE_CHANGED_THERE -> {
                requireNoCopy(record, item.theirs?.title.orEmpty())
                // It comes back as a new transaction, because its account here is no longer known.
                record.transactionId?.let { sync.pendingFor(it) }?.let { dao.acknowledge(it.id) }
                sync.update(record.copy(transactionId = null))
            }
            SyncReviewKind.NEW, SyncReviewKind.INVALID -> throw IllegalArgumentException("There is no version to use.")
        }
    }

    override suspend fun keepMine(item: SyncReviewItem) = atomically {
        val record = current(item)
        val id = requireNotNull(record.transactionId) { "This phone has no version to keep." }
        sync.update(record.settled(item.revision))
        // A new change ID, based on the revision the person just saw.
        dao.enqueue(PendingChangeEntity(transactionId = id, operation = if (item.mine != null) "UPSERT" else "DELETE"))
    }
}

/** The names of this row's accounts, for a server that accepts them. */
internal suspend fun TransactionDao.syncAccountNames(row: TransactionEntity) = SyncAccountNames(
    accountById(row.accountId)?.let { syncAccountName(it.name) },
    row.toAccountId?.takeIf { row.type == TransactionType.TRANSFER.name }?.let { accountById(it) }?.let { syncAccountName(it.name) })

/** What may leave this device for this row; null unless it is a confirmed peso transaction. */
internal fun TransactionEntity.syncContent(): SyncContent? = if (status != "CONFIRMED" || currency != "PHP") null
    else SyncContent(title, amountMinor, currency, TransactionType.valueOf(type), category, occurredAtMillis, feeMinor)
