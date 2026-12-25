package ph.notifly.data.local

import ph.notifly.domain.model.withoutDefaultAccountNote
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.TRANSFER_WINDOW
import ph.notifly.domain.model.inboundLeg
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.isTransferPairWith
import ph.notifly.domain.model.duplicateReferences
import ph.notifly.domain.model.requiresDuplicateResolution

@Dao
interface RawCaptureDao : LedgerDao {
    @Query("SELECT * FROM raw_captures WHERE (:result IS NULL OR result = :result) ORDER BY capturedAtMillis DESC")
    fun observeLog(result: String?): Flow<List<RawCaptureEntity>>

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun record(entity: RawCaptureEntity): Long

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun reserveReceipt(receipt: CaptureReceiptEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM capture_receipts WHERE fingerprint = :fingerprint)")
    suspend fun hasReceipt(fingerprint: String): Boolean

    /** Records a capture atomically, returning `-1` when its fingerprint was already reserved. */
    @androidx.room.Transaction
    suspend fun recordOnce(capture: RawCaptureEntity): Long {
        if (capture.fingerprint != null && reserveReceipt(CaptureReceiptEntity(capture.fingerprint)) == -1L) return -1L
        return record(capture)
    }

    /**
     * Detaches [fingerprint] from its log entry when no draft or transaction came from it, returning 1, or 0 when one still does.
     * A receipt merged into a transfer leaves no capture ID there, so any merged transfer of [amountMinor] with
     * [sourceApp] on either side counts as using it.
     */
    @Query("UPDATE raw_captures SET fingerprint = NULL WHERE fingerprint = :fingerprint " +
        "AND NOT EXISTS (SELECT 1 FROM captured_drafts d WHERE d.captureId = raw_captures.id) " +
        "AND NOT EXISTS (SELECT 1 FROM transactions t WHERE t.captureId = raw_captures.id " +
        "OR (t.type = 'TRANSFER' AND t.amountMinor = :amountMinor AND (t.fromApp = :sourceApp OR t.toApp = :sourceApp)))")
    suspend fun detachUnusedFingerprint(fingerprint: String, amountMinor: Long?, sourceApp: String?): Int

    @Query("DELETE FROM capture_receipts WHERE fingerprint = :fingerprint")
    suspend fun deleteReceipt(fingerprint: String)

    @androidx.room.Transaction
    suspend fun releaseUnusedReceipt(fingerprint: String, amountMinor: Long?, sourceApp: String?) {
        if (detachUnusedFingerprint(fingerprint, amountMinor, sourceApp) > 0) deleteReceipt(fingerprint)
    }

    @Insert
    suspend fun insertTransactionRow(entity: TransactionEntity): Long

    @androidx.room.Transaction
    suspend fun insertTransaction(entity: TransactionEntity): Long {
        invalidateEvidence(entity)
        return insertTransactionRow(entity)
    }

    /**
     * Returns review drafts matching the amount in minor units and currency, newest occurrence first.
     * [sinceMillis] is an inclusive Unix epoch millisecond cutoff; there is no upper time bound.
     */
    @Query(
        "SELECT * FROM transactions WHERE status = 'NEEDS_REVIEW' AND amountMinor = :amountMinor " +
            "AND currency = :currency AND occurredAtMillis >= :sinceMillis ORDER BY occurredAtMillis DESC",
    )
    suspend fun needsReviewCandidates(amountMinor: Long, currency: String, sinceMillis: Long): List<TransactionEntity>

    /** Whether the package is marked as a finance app, regardless of its listening setting. */
    @Query("SELECT EXISTS(SELECT 1 FROM allowed_apps WHERE packageName = :packageName AND finance = 1)")
    suspend fun isFinance(packageName: String): Boolean

    @Query("SELECT c.* FROM categories c JOIN allowed_apps a ON a.categoryId = c.id WHERE a.packageName = :packageName AND a.listening = 1 AND a.finance = 0 AND c.archived = 0 AND c.type = 'EXPENSE' AND NOT EXISTS (SELECT 1 FROM account_apps WHERE packageName = :packageName)")
    suspend fun appCategory(packageName: String): CategoryEntity?

    @Query("SELECT sourceApp FROM raw_captures WHERE id = :id")
    suspend fun sourceAppFor(id: Long): String?

    @Query("UPDATE transactions SET type = :type, category = :category, title = :title, fromApp = :fromApp, toApp = :toApp, revision = revision + 1 WHERE id = :id")
    suspend fun mergeIntoTransferRow(id: Long, type: String, category: String, title: String, fromApp: String, toApp: String)

    @androidx.room.Transaction
    suspend fun mergeIntoTransfer(id: Long, type: String, category: String, title: String, fromApp: String, toApp: String) {
        byId(id)?.let { invalidateEvidence(it) }
        mergeIntoTransferRow(id, type, category, title, fromApp, toApp)
        byId(id)?.let { invalidateEvidence(it) }
    }

    /**
     * Stores a unique capture and its review draft atomically, returning the capture ID or `-1` for a duplicate.
     *
     * If the draft is the other side of a transfer already awaiting review (same amount and
     * currency, opposite leg directions, different finance apps, at most [TRANSFER_WINDOW] apart),
     * the newest matching row is merged into a single TRANSFER with both ends set instead of inserting
     * a second draft. A merged row has no single direction, so it never pairs again. The incoming
     * capture is kept and the row is confirmed: a transfer between the user's own accounts is already processed.
     * Database and entity-conversion failures propagate and roll back the operation.
     *
     * @throws IllegalArgumentException if [transaction] is not awaiting review.
     */
    @androidx.room.Transaction
    suspend fun recordParsed(capture: RawCaptureEntity, transaction: TransactionEntity): Long {
        require(transaction.status == "NEEDS_REVIEW")
        return recordDraft(capture, CapturedDraftEntity(captureId = null, title = transaction.title,
            amountMinor = transaction.amountMinor, type = transaction.type,
            inbound = transaction.toDomain().inboundLeg, occurredAtMillis = transaction.occurredAtMillis,
            sourceApp = transaction.sourceApp.orEmpty(), accountId = transaction.accountId.takeIf { it > 0 },
            toAccountId = transaction.toAccountId, accountHint = null, identifiers = transaction.identifiers))
    }

    /** A hand-set rule's account beats capture's guess, except a printed last four that names a different account. */
    suspend fun ruleAccount(draft: CapturedDraftEntity): Long? {
        val id = ruleAccountId(draft.title, draft.type, draft.sourceApp) ?: return null
        val hint = draft.accountHint ?: return id
        return id.takeIf { accountById(it)?.lastFour == hint }
    }

    /** Captures are peso rows, so only a live peso account can receive one. */
    suspend fun capturable(id: Long): Boolean = accountById(id)?.let { !it.archived && it.currency == "PHP" } == true

    @androidx.room.Transaction
    suspend fun recordDraft(capture: RawCaptureEntity, draft: CapturedDraftEntity): Long {
        require(draft.amountMinor > 0 && draft.type in listOf("INCOME", "EXPENSE", "TRANSFER"))
        require(draft.feeMinor >= 0 && (draft.type == "TRANSFER" || draft.feeMinor == 0L) && draft.amountMinor <= Long.MAX_VALUE - draft.feeMinor)
        val ruled = ruleAccount(draft)?.takeIf { capturable(it) }
        val captured = draft.accountId?.takeIf { capturable(it) }
        // The note about capture's default is false once a merchant rule replaces that account or it can no longer be used.
        val captureId = recordOnce(if (ruled == null && captured != null) capture else capture.copy(reason = capture.reason.withoutDefaultAccountNote()))
        if (captureId == -1L) return -1L
        val incoming = draft.copy(captureId = captureId,
            identifiers = draft.identifiers ?: capture.identifiers,
            accountId = ruled ?: captured,
            toAccountId = draft.toAccountId?.takeIf { capturable(it) })
        val accountId = incoming.accountId
        val inbound = incoming.inbound
        val references = decodeIdentifiers(incoming.identifiers).duplicateReferences()
        val referenceMatch = references.isNotEmpty() && (referenceCandidates(incoming.amountMinor, "PHP").any {
            decodeIdentifiers(it.identifiers).duplicateReferences().any { reference -> reference in references }
        } || drafts().any { it.amountMinor == incoming.amountMinor &&
            decodeIdentifiers(it.identifiers).duplicateReferences().any { reference -> reference in references } })
        val window = TRANSFER_WINDOW.inWholeMilliseconds
        val candidates = if (referenceMatch || accountId == null || inbound == null || incoming.toAccountId != null) emptyList()
        else needsReviewCandidates(incoming.amountMinor, "PHP", incoming.occurredAtMillis - window)
            // Confirming a member of an unresolved group is rejected, which would roll back this unrelated capture.
            .filterNot { candidate -> duplicateGroupFor(candidate).map { it.toDomain() }.requiresDuplicateResolution() }
            .map { it.toDomain() }.filter {
            it.captureId != null && (it.sourceApp != incoming.sourceApp || it.type == TransactionType.TRANSFER && incoming.type == "TRANSFER") && it.accountId != accountId && capturable(it.accountId) && it.inboundLeg == !inbound &&
                (it.occurredAt.toEpochMilliseconds() - incoming.occurredAtMillis) in -window..window
        }
        val pending = if (referenceMatch || accountId == null || inbound == null || incoming.toAccountId != null) emptyList()
        else drafts().filter { (it.sourceApp != incoming.sourceApp || it.type == "TRANSFER" && incoming.type == "TRANSFER") && it.accountId != null && it.accountId != accountId && it.inbound == !inbound &&
            it.toAccountId == null && capturable(it.accountId!!) && it.amountMinor == incoming.amountMinor &&
            (it.occurredAtMillis - incoming.occurredAtMillis) in -window..window }
        if (candidates.size + pending.size == 1) {
            val other = candidates.singleOrNull()
            val otherDraft = pending.singleOrNull()
            val otherAccountId = other?.accountId ?: otherDraft!!.accountId!!
            val from = if (inbound == false) accountId!! else otherAccountId
            val to = if (inbound == true) accountId!! else otherAccountId
            val fromName = accountById(from)?.name ?: "Account"
            val toName = accountById(to)?.name ?: "Account"
            saveLocally(TransactionEntity(id = other?.id ?: 0, title = "$fromName → $toName",
                amountMinor = incoming.amountMinor, currency = "PHP", type = "TRANSFER", status = "CONFIRMED",
                category = "Transfer", occurredAtMillis = other?.occurredAt?.toEpochMilliseconds() ?: incoming.occurredAtMillis,
                sourceApp = other?.sourceApp ?: incoming.sourceApp, captureId = other?.captureId ?: incoming.captureId,
                note = "", accountId = from, toAccountId = to,
                fromApp = if (inbound == false) incoming.sourceApp else other?.sourceApp ?: otherDraft?.sourceApp,
                toApp = if (inbound == true) incoming.sourceApp else other?.sourceApp ?: otherDraft?.sourceApp,
                // The fee is charged to the sending side, so only an outbound leg can carry it.
                feeMinor = if (inbound == false) incoming.feeMinor else otherDraft?.feeMinor ?: other?.feeMinor ?: 0,
                identifiers = encodeIdentifiers((other?.identifiers.orEmpty() +
                    decodeIdentifiers(otherDraft?.identifiers).orEmpty() + decodeIdentifiers(incoming.identifiers).orEmpty()).distinct())))
            otherDraft?.let { deleteDraft(it.id) }
        } else if (accountId != null && (incoming.type != "TRANSFER" || incoming.toAccountId != null) && inbound != null) {
            val category = ruleCategoryId(incoming.title, incoming.type)?.let { categoryById(it) }
                ?: if (incoming.type == "EXPENSE") appCategory(incoming.sourceApp) else null
            saveLocally(TransactionEntity(title = incoming.title, amountMinor = incoming.amountMinor, currency = "PHP",
                type = incoming.type, status = if (incoming.type == "TRANSFER") "CONFIRMED" else "NEEDS_REVIEW", category = if (incoming.type == "TRANSFER") "Transfer" else category?.name ?: "Other",
                categoryId = category?.id,
                occurredAtMillis = incoming.occurredAtMillis, sourceApp = incoming.sourceApp,
                captureId = captureId, note = "", accountId = accountId, toAccountId = incoming.toAccountId,
                feeMinor = if (incoming.type == "TRANSFER") incoming.feeMinor else 0, identifiers = incoming.identifiers))
        } else insertDraft(incoming)
        return captureId
    }

    @Query("DELETE FROM raw_captures")
    suspend fun clearLog()

    @Query("UPDATE raw_captures SET body = NULL, extras = NULL")
    suspend fun redactBodies()

    @Query("DELETE FROM raw_captures WHERE capturedAtMillis < :cutoffMillis")
    suspend fun purgeExpired(cutoffMillis: Long)
}
