package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.MergePreview
import ph.notifly.domain.model.SyncReviewItem

/**
 * Versions from other devices that wait for the person. Every decision commits in full or fails without writing,
 * and fails if the server or this phone's copy changed after [SyncReviewItem] was shown.
 */
interface SyncReviewRepository {
    fun observeItems(): Flow<List<SyncReviewItem>>
    /** Not null while uploads wait for the person to approve joining the server's ledger. */
    fun observeMerge(): Flow<MergePreview?>
    /** Starts uploads. [linkMatches] treats identical transactions on both sides as the same one. */
    suspend fun approveMerge(expected: MergePreview, linkMatches: Boolean)
    /** Adds new transactions to [accountId] as confirmed. Transfers also need [toAccountId], one at a time. */
    suspend fun accept(items: List<SyncReviewItem>, accountId: Long, toAccountId: Long? = null)
    /** Ignores new transactions on this phone only; other devices keep them. */
    suspend fun discard(items: List<SyncReviewItem>)
    /** Replaces or deletes this phone's copy. [toAccountId] is needed when the change made it a transfer. */
    suspend fun useTheirs(item: SyncReviewItem, toAccountId: Long? = null)
    /** Keeps this phone's copy, or its deletion, and sends it to the other devices. */
    suspend fun keepMine(item: SyncReviewItem)
}
