package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import ph.notifly.domain.model.ColumnMapping
import ph.notifly.domain.model.Debt
import ph.notifly.domain.model.NotificationIdentifier
import ph.notifly.domain.model.PurchaseRefund
import ph.notifly.domain.model.PurchaseShare
import ph.notifly.domain.model.SplitLine
import ph.notifly.domain.model.duplicateGroup
import ph.notifly.domain.model.MissionTransactionExclusion
import ph.notifly.domain.model.Tag
import kotlin.time.Instant
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus

interface TransactionRepository {
    fun observePurchaseRefunds(): Flow<List<PurchaseRefund>> = flowOf(emptyList())
    fun observePurchaseShares(): Flow<List<PurchaseShare>> = flowOf(emptyList())
    fun observeMissionExclusions(): Flow<List<MissionTransactionExclusion>> = flowOf(emptyList())
    /** Every split line's transaction ID mapped to its purchase's anchor ID; ordinary rows are absent. */
    fun observePurchaseAnchors(): Flow<Map<Long, Long>> = flowOf(emptyMap())
    suspend fun linkPurchaseRefund(purchaseId: Long, refundTransactionId: Long, personalMinor: Long, friendMinor: Long) { throw IllegalArgumentException("Refunds are unavailable.") }
    suspend fun unlinkPurchaseRefund(refundTransactionId: Long) { throw IllegalArgumentException("Refunds are unavailable.") }
    suspend fun sharePurchase(purchaseId: Long, debt: Debt): Long = throw IllegalArgumentException("Sharing is unavailable.")
    suspend fun setMissionExcluded(todoId: Long, transactionId: Long, excluded: Boolean) { throw IllegalArgumentException("Mission exclusions are unavailable.") }

    fun observeTags(): Flow<List<Tag>> = flowOf(emptyList())
    /** Tag IDs by transaction ID; untagged transactions are absent. */
    fun observeTransactionTags(): Flow<Map<Long, Set<Long>>> = flowOf(emptyMap())
    suspend fun createTag(name: String): Long = throw IllegalArgumentException(TAGS_UNAVAILABLE)
    suspend fun renameTag(id: Long, name: String): Unit = throw IllegalArgumentException(TAGS_UNAVAILABLE)
    /** Removes the tag from every transaction; amounts, categories, review status and mission links stay unchanged. */
    suspend fun deleteTag(id: Long): Unit = throw IllegalArgumentException(TAGS_UNAVAILABLE)
    /** Replaces the tags of one saved transaction without changing the transaction itself. */
    suspend fun setTransactionTags(transactionId: Long, tagIds: Set<Long>): Unit = throw IllegalArgumentException(TAGS_UNAVAILABLE)
    /** Adds ([attach]) or removes one tag on each listed transaction atomically; returns how many changed. */
    suspend fun changeTag(transactionIds: Collection<Long>, tagId: Long, attach: Boolean): Int = throw IllegalArgumentException(TAGS_UNAVAILABLE)

    fun observeAll(): Flow<List<Transaction>>
    fun observeByStatus(status: TransactionStatus): Flow<List<Transaction>>
    /**
     * Observes confirmed rows at or after [since], newest occurrence first, then newest creation.
     * Supply a nonnegative [limit] to cap each emitted list; zero yields empty lists.
     */
    fun observeConfirmedSince(since: Instant, limit: Int): Flow<List<Transaction>>
    suspend fun byId(id: Long): Transaction?
    /** A conservative notification-action candidate, or null when the capture needs review in the app. */
    suspend fun captureActionCandidate(captureId: Long): Transaction? = null
    /** Current uniquely linked transaction, for validating an opaque notification action token. */
    suspend fun captureActionCurrent(captureId: Long): Transaction? = null
    /** Confirms only the unchanged eligible snapshot; returns the confirmed snapshot or null if stale. */
    suspend fun confirmCapture(expected: Transaction): Transaction? = null
    /** Reverts only the unchanged confirmed snapshot. A stale or repeated undo returns false. */
    suspend fun undoCapture(expectedConfirmed: Transaction): Boolean = false
    suspend fun upsert(transaction: Transaction): Long
    /** Puts a review row back as it was, even when the account or category it had is archived since. */
    suspend fun restoreReview(previous: Transaction) { upsert(previous) }
    /** The rows of the purchase holding [id], anchor first; just that row when it isn't split. */
    suspend fun splitGroup(id: Long): List<Transaction> = listOfNotNull(byId(id))
    /**
     * Atomically reallocates the unchanged purchase [expected] (from [splitGroup]) into [lines]; the anchor keeps its
     * capture identity and the total never changes. Returns the row IDs in line order. Stale or invalid requests fail without writing.
     */
    suspend fun allocate(expected: List<Transaction>, lines: List<SplitLine>): List<Long> =
        throw IllegalArgumentException("Splitting is unavailable in this transaction store.")
    /** Atomically appends drafts, skipping exact duplicates. Progress counts processed rows, starting at zero; only return means committed. */
    suspend fun importTransactions(transactions: List<Transaction>, onProgress: suspend (Int) -> Unit = {}): Int
    /**
     * Adds [rows] as one undoable batch and fills missing references on the [enrich] rows; nothing else on them changes.
     * [tags] holds tag names per row, in row order; unknown names become new tags.
     */
    suspend fun importBatch(rows: List<Transaction>, enrich: Map<Long, List<NotificationIdentifier>> = emptyMap(),
                            tags: List<List<String>> = emptyList(), onProgress: suspend (Int) -> Unit = {}): ImportOutcome =
        throw IllegalArgumentException("Batch import is unavailable in this transaction store.")
    /** Removes the batch's untouched review rows; confirmed, edited or linked rows stay. */
    suspend fun undoImportBatch(batchId: Long): ImportUndo =
        throw IllegalArgumentException("Undo is unavailable in this transaction store.")
    fun observeLatestImportBatch(): Flow<ImportBatchInfo?> = flowOf(null)
    fun observeColumnMappings(): Flow<List<ColumnMapping>> = flowOf(emptyList())
    suspend fun saveColumnMapping(mapping: ColumnMapping): Unit = throw IllegalArgumentException("Mappings are unavailable in this transaction store.")
    suspend fun deleteColumnMapping(name: String): Unit = throw IllegalArgumentException("Mappings are unavailable in this transaction store.")
    suspend fun delete(id: Long)
    /** Deletes unchanged saved rows atomically; the temporary Undo restores exact rows and links or fails without writing. */
    suspend fun deleteRecoverably(expected: List<Transaction>): suspend () -> Unit =
        throw IllegalArgumentException("Undo is unavailable in this transaction store.")
    /**
     * Confirms [keepId] and deletes the other inspected candidates in one commit, using normal deletion/link rules.
     * [candidateIds] must be the complete current reference group: a concurrent capture forces a reload.
     * Retrying the same retained ID after success is a no-op; a competing choice fails without writing.
     */
    suspend fun resolveDuplicates(keepId: Long, candidateIds: Set<Long>): Long
    /** The reference group of the saved row [id], matching a split purchase by its total; empty when the row is missing. */
    suspend fun duplicateGroupOf(id: Long): List<Transaction> =
        byId(id)?.let { row -> duplicateGroup(row, observeAll().first()) }.orEmpty()
    /**
     * Runs [block] so every write it makes through this app's repositories commits together or not at all.
     * A throw or cancellation inside [block] rolls all of them back, including sync-queue entries.
     * Observers see nothing until the whole block commits. Implementations without a shared store just run [block].
     */
    suspend fun <T> atomically(block: suspend () -> T): T = block()
    /** Confirmed only. NEEDS_REVIEW must not move the headline balance. */
    fun observeConfirmedNetMinor(): Flow<Long>
}

private const val TAGS_UNAVAILABLE = "Tags are unavailable here."

data class ImportOutcome(val batchId: Long, val inserted: Int, val enriched: Int)
data class ImportUndo(val removed: Int, val kept: Int)
/** The most recent import: [remaining] rows still belong to it. */
data class ImportBatchInfo(val batchId: Long, val importedAtMillis: Long, val remaining: Int)
