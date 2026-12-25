package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture

interface CaptureRepository {
    fun observeLog(filter: CaptureResult? = null): Flow<List<RawCapture>>
    suspend fun hasReceipt(fingerprint: String): Boolean
    /**
     * Lets something the person imports by hand be imported again once its draft or transaction is gone, or if it never
     * made one. The old log entry stays. An import stays blocked when nothing shows whether it is still in use: its log
     * entry was cleared or expired, or it merged into a transfer that kept the other side's capture.
     */
    suspend fun releaseUnusedReceipt(fingerprint: String)
    suspend fun record(capture: RawCapture): Long
    suspend fun recordDraft(capture: RawCapture, draft: ph.notifly.domain.model.CapturedDraft): Long
    /**
     * Atomically saves the capture and the bill it proposes, which is deduplicated like [BillRepository.recordDetected].
     * Both commit or neither does, so a replay can never find a receipt without its bill. -1 means already captured
     * and no bill is added.
     */
    suspend fun recordBill(capture: RawCapture, bill: ph.notifly.domain.model.Bill): Long
    /**
     * Atomically saves the capture and the statement draft it proposes, like [recordBill]. A repeat of a waiting draft or
     * of a saved statement adds no second one. -1 means already captured.
     */
    suspend fun recordStatement(capture: RawCapture, draft: ph.notifly.domain.model.StatementDraft): Long
    /** Atomically save the capture and its unconfirmed draft; -1 means already captured. */
    suspend fun recordParsed(capture: RawCapture, transaction: ph.notifly.domain.model.Transaction): Long
    suspend fun clearLog()
    /** Blanks [RawCapture.body] in place when the user revokes retention. */
    suspend fun redactBodies()
    suspend fun purgeExpired()
}
