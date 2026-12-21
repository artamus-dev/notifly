package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.NotificationIdentifier
import ph.notifly.domain.model.RuleMatch
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.accountFor
import ph.notifly.domain.model.learnStep
import ph.notifly.domain.model.matchFor
import ph.notifly.domain.model.merchantKey
import ph.notifly.domain.model.disbursementType
import ph.notifly.domain.model.paymentType
import ph.notifly.domain.model.SplitLine
import ph.notifly.domain.model.splitBlocker
import ph.notifly.domain.model.splitLineError
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.todoProgress
import ph.notifly.domain.model.duplicateGroup
import ph.notifly.domain.model.hasDuplicateReference
import ph.notifly.domain.model.requiresDuplicateResolution
import ph.notifly.domain.model.duplicateReferences
import ph.notifly.domain.model.tagKey
import ph.notifly.domain.model.validTagName

private object MathSafeRevision {
    fun next(revision: Long): Long {
        require(revision < Long.MAX_VALUE) { "Transaction revision exhausted." }
        return revision + 1
    }
}

@Dao
interface TransactionDao : ReconciliationQueries {
    @Query("SELECT * FROM purchase_refunds") fun observePurchaseRefunds(): Flow<List<PurchaseRefundEntity>>
    @Query("SELECT * FROM purchase_shares") fun observePurchaseShares(): Flow<List<PurchaseShareEntity>>
    @Query("SELECT * FROM mission_transaction_exclusions WHERE transactionId = :id") suspend fun exclusionsForTransaction(id: Long): List<MissionTransactionExclusionEntity>
    @Query("SELECT * FROM mission_transaction_exclusions") fun observeMissionExclusions(): Flow<List<MissionTransactionExclusionEntity>>
    @Query("SELECT * FROM purchase_refunds WHERE purchaseId = :id") suspend fun refundsForPurchase(id: Long): List<PurchaseRefundEntity>
    @Query("SELECT * FROM purchase_refunds WHERE refundTransactionId = :id") suspend fun refundForCredit(id: Long): PurchaseRefundEntity?
    @Query("SELECT * FROM purchase_shares WHERE purchaseId = :id") suspend fun shareForPurchase(id: Long): PurchaseShareEntity?
    @Query("SELECT COUNT(*) FROM debt_payments p JOIN purchase_shares s ON s.debtId = p.debtId WHERE p.transactionId = :id") suspend fun sharedPaymentLinks(id: Long): Int
    @Query("SELECT COUNT(*) FROM debt_payments p JOIN purchase_shares s ON s.debtId = p.debtId JOIN transactions t ON t.id = p.transactionId WHERE s.purchaseId = :id AND t.type = 'EXPENSE'") suspend fun sharedReturns(id: Long): Int
    @Query("SELECT COUNT(*) FROM purchase_shares WHERE debtId = :id") suspend fun sharesForDebt(id: Long): Int
    @Query("SELECT COUNT(*) FROM todos WHERE id = :id") suspend fun missionExists(id: Long): Int
    @Insert suspend fun insertRefund(value: PurchaseRefundEntity)
    @Insert suspend fun insertShare(value: PurchaseShareEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertExclusion(value: MissionTransactionExclusionEntity)
    @Query("DELETE FROM purchase_refunds WHERE refundTransactionId = :id") suspend fun removeRefundRow(id: Long)
    @androidx.room.Transaction suspend fun removeRefund(id: Long) {
        val refund = refundForCredit(id) ?: return
        require(refund.friendMinor == 0L || sharedReturns(refund.purchaseId) == 0) { "Unlink return payments first." }
        removeRefundRow(id)
    }
    @Query("DELETE FROM mission_transaction_exclusions WHERE todoId = :todoId AND transactionId = :transactionId") suspend fun removeExclusion(todoId: Long, transactionId: Long)
    @Query("DELETE FROM mission_transaction_exclusions WHERE transactionId = :id") suspend fun removeExclusionsForTransaction(id: Long)

    @androidx.room.Transaction
    suspend fun linkPurchaseRefund(purchaseId: Long, creditId: Long, personalMinor: Long, friendMinor: Long) {
        val purchase = requireNotNull(byId(purchaseId)) { "Purchase no longer exists." }
        val credit = requireNotNull(byId(creditId)) { "Refund no longer exists." }
        require(sharedPaymentLinks(purchaseId) == 0) { "A shared-debt return cannot be used as a purchase." }
        require(purchase.currency == "PHP") { "Shared expenses and refunds are available for peso purchases only." }
        require(purchase.type == "EXPENSE" && purchase.status == "CONFIRMED" && credit.type == "INCOME" && credit.status == "CONFIRMED" && purchase.currency == credit.currency) { "Choose a confirmed purchase and confirmed income." }
        require(personalMinor >= 0 && friendMinor >= 0 && personalMinor <= credit.amountMinor && friendMinor == credit.amountMinor - personalMinor) { "Allocate the full refund." }
        require(refundForCredit(creditId) == null && debtPaymentDirections(creditId).isEmpty() && debtDisbursementDirections(creditId).isEmpty()) { "That income is already linked." }
        val share = shareForPurchase(purchaseId)?.shareMinor ?: 0L
        val refunds = refundsForPurchase(purchaseId)
        val remainingPersonal = refunds.fold(purchase.amountMinor - share) { remaining, refund -> remaining - refund.personalMinor }
        val remainingFriend = refunds.fold(share) { remaining, refund -> remaining - refund.friendMinor }
        require(personalMinor <= remainingPersonal && friendMinor <= remainingFriend) { "Refund exceeds the remaining share of this purchase." }
        insertRefund(PurchaseRefundEntity(purchaseId, creditId, personalMinor, friendMinor))
    }

    @androidx.room.Transaction
    suspend fun setMissionExcluded(todoId: Long, transactionId: Long, excluded: Boolean) {
        if (excluded) {
            require(missionExists(todoId) > 0 && byId(transactionId) != null) { "Mission or transaction no longer exists." }
            insertExclusion(MissionTransactionExclusionEntity(todoId, transactionId))
        } else removeExclusion(todoId, transactionId)
    }

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE") fun observeTags(): Flow<List<TagEntity>>
    @Query("SELECT * FROM transaction_tags") fun observeTransactionTags(): Flow<List<TransactionTagEntity>>
    @Query("SELECT * FROM tags WHERE id = :id") suspend fun tagById(id: Long): TagEntity?
    @Query("SELECT * FROM tags WHERE nameKey = :key") suspend fun tagByKey(key: String): TagEntity?
    @Query("SELECT tagId FROM transaction_tags WHERE transactionId = :id") suspend fun tagIdsFor(id: Long): List<Long>
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertTag(tag: TagEntity): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertTransactionTags(rows: List<TransactionTagEntity>)
    @Query("UPDATE tags SET name = :name, nameKey = :key WHERE id = :id") suspend fun renameTagRow(id: Long, name: String, key: String)
    @Query("DELETE FROM tags WHERE id = :id") suspend fun deleteTagRow(id: Long)
    @Query("DELETE FROM transaction_tags WHERE transactionId = :transactionId AND tagId = :tagId") suspend fun removeTransactionTag(transactionId: Long, tagId: Long)
    @Query("DELETE FROM transaction_tags WHERE transactionId = :id") suspend fun removeTagsForTransaction(id: Long)
    @Query("DELETE FROM transaction_tags WHERE tagId = :id") suspend fun removeTagLinks(id: Long)

    @androidx.room.Transaction
    suspend fun createTag(name: String): Long {
        val clean = validTagName(name)
        require(tagByKey(tagKey(clean)) == null) { "A tag with this name already exists." }
        return insertTag(TagEntity(name = clean, nameKey = tagKey(clean)))
    }

    /** The existing tag with this name ignoring case, or a new one. */
    suspend fun tagNamed(name: String): Long {
        val clean = validTagName(name)
        return tagByKey(tagKey(clean))?.id ?: insertTag(TagEntity(name = clean, nameKey = tagKey(clean)))
    }

    @androidx.room.Transaction
    suspend fun renameTag(id: Long, name: String) {
        requireNotNull(tagById(id)) { "This tag no longer exists." }
        val clean = validTagName(name)
        require(tagByKey(tagKey(clean))?.id.let { it == null || it == id }) { "A tag with this name already exists." }
        renameTagRow(id, clean, tagKey(clean))
    }

    /** Removes the tag and its links; the transactions themselves are untouched. */
    @androidx.room.Transaction
    suspend fun deleteTag(id: Long) { removeTagLinks(id); deleteTagRow(id) }

    /** Tag links live beside the row, so the transaction's revision, status and sync queue never change. */
    @androidx.room.Transaction
    suspend fun setTransactionTags(transactionId: Long, tagIds: Set<Long>) {
        requireNotNull(byId(transactionId)) { "This transaction no longer exists." }
        require(tagIds.all { tagById(it) != null }) { "A chosen tag no longer exists. Choose again." }
        val current = tagIdsFor(transactionId).toSet()
        (current - tagIds).forEach { removeTransactionTag(transactionId, it) }
        insertTransactionTags((tagIds - current).map { TransactionTagEntity(transactionId, it) })
    }

    /** Adds or removes one tag on every transaction in [transactionIds]; returns how many changed. */
    @androidx.room.Transaction
    suspend fun changeTag(transactionIds: Collection<Long>, tagId: Long, attach: Boolean): Int {
        requireNotNull(tagById(tagId)) { "This tag no longer exists." }
        return transactionIds.distinct().count { id ->
            requireNotNull(byId(id)) { "A selected transaction no longer exists. Select again." }
            val has = tagId in tagIdsFor(id)
            when {
                attach && !has -> { insertTransactionTags(listOf(TransactionTagEntity(id, tagId))); true }
                !attach && has -> { removeTransactionTag(id, tagId); true }
                else -> false
            }
        }
    }

    suspend fun requireUnlinked(id: Long) {
        require(refundsForPurchase(id).isEmpty() && refundForCredit(id) == null && shareForPurchase(id) == null) { "Remove purchase refund and share links first." }
    }

    @Query("SELECT * FROM transactions ORDER BY occurredAtMillis DESC, createdAtMillis DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE status = :status ORDER BY occurredAtMillis DESC")
    fun observeByStatus(status: String): Flow<List<TransactionEntity>>

    /**
     * Observes confirmed rows at or after [sinceMillis] (Unix epoch milliseconds), ordered by
     * occurrence then creation, newest first. [limit] is a row cap; zero returns none, negative is unlimited.
     */
    @Query("SELECT * FROM transactions WHERE status = 'CONFIRMED' AND occurredAtMillis >= :sinceMillis ORDER BY occurredAtMillis DESC, createdAtMillis DESC LIMIT :limit")
    fun observeConfirmedSince(sinceMillis: Long, limit: Int): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun byId(id: Long): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE captureId = :captureId")
    suspend fun byCaptureId(captureId: Long): List<TransactionEntity>

    @Query("SELECT * FROM captured_drafts WHERE amountMinor = :amountMinor")
    suspend fun captureDraftCandidates(amountMinor: Long): List<CapturedDraftEntity>

    /** Only unambiguous account assignments can be confirmed outside the editor. */
    suspend fun captureEligible(row: TransactionEntity): Boolean {
        if (row.status != "NEEDS_REVIEW" || row.type !in listOf("INCOME", "EXPENSE") ||
            row.captureId == null || row.sourceApp.isNullOrBlank() || row.title.isBlank() ||
            row.amountMinor <= 0 || row.currency != "PHP" || row.feeMinor != 0L || row.toAccountId != null) return false
        if (linkedAccountIds(row.sourceApp) != listOf(row.accountId)) return false
        val references = decodeIdentifiers(row.identifiers).duplicateReferences()
        if (references.isNotEmpty() && captureDraftCandidates(row.amountMinor).any { draft ->
                decodeIdentifiers(draft.identifiers).duplicateReferences().any { it in references }
            }) return false
        val group = duplicateGroupFor(row)
        return group.none { it.id != row.id } && !group.map { it.toDomain() }.requiresDuplicateResolution()
    }

    @androidx.room.Transaction
    suspend fun captureCandidate(captureId: Long): TransactionEntity? {
        val row = byCaptureId(captureId).singleOrNull() ?: return null
        return row.takeIf { captureEligible(it) }
    }

    @androidx.room.Transaction
    suspend fun confirmCapture(expected: TransactionEntity): TransactionEntity? {
        if (expected.captureId == null || captureCandidate(expected.captureId) != expected) return null
        saveLocally(expected.copy(status = "CONFIRMED"))
        return byId(expected.id)
    }

    @androidx.room.Transaction
    suspend fun undoCapture(expected: TransactionEntity): Boolean {
        if (expected.status != "CONFIRMED" || expected.captureId == null ||
            expected.type !in listOf("INCOME", "EXPENSE") || byId(expected.id) != expected) return false
        saveLocally(expected.copy(status = "NEEDS_REVIEW"))
        return true
    }

    @Query("SELECT * FROM transactions")
    suspend fun all(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE amountMinor = :amountMinor AND currency = :currency")
    suspend fun referenceCandidates(amountMinor: Long, currency: String): List<TransactionEntity>

    suspend fun duplicateGroupFor(entity: TransactionEntity): List<TransactionEntity> {
        if (decodeIdentifiers(entity.identifiers).duplicateReferences().isEmpty())
            return if (entity.id == 0L) emptyList() else listOf(entity)
        // A split purchase's anchor keeps the capture reference, so it matches by the purchase total, not its own line.
        val total = purchaseTotal(entity.id) ?: entity.amountMinor
        val candidates = (referenceCandidates(total, entity.currency) + splitAnchorCandidates(total, entity.currency)).distinctBy { it.id }
        val effective = candidates.map { it.copy(amountMinor = purchaseTotal(it.id) ?: it.amountMinor).toDomain() }
        val ids = duplicateGroup(entity.copy(amountMinor = total).toDomain(), effective).map { it.id }.toSet()
        return candidates.filter { it.id in ids }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertPurchaseLines(rows: List<PurchaseLineEntity>)
    @Query("SELECT anchorId FROM purchase_lines WHERE transactionId = :id") suspend fun anchorOf(id: Long): Long?
    @Query("SELECT t.* FROM transactions t JOIN purchase_lines l ON l.transactionId = t.id WHERE l.anchorId = :anchorId ORDER BY (t.id = :anchorId) DESC, t.id")
    suspend fun purchaseRows(anchorId: Long): List<TransactionEntity>
    @Query("DELETE FROM purchase_lines WHERE anchorId = :anchorId") suspend fun clearPurchaseLines(anchorId: Long)
    @Query("SELECT SUM(m.amountMinor) FROM purchase_lines g JOIN transactions m ON m.id = g.transactionId WHERE g.anchorId = :anchorId")
    suspend fun purchaseTotal(anchorId: Long): Long?
    @Query("SELECT t.* FROM transactions t WHERE t.currency = :currency AND t.id IN (SELECT g.anchorId FROM purchase_lines g JOIN transactions m ON m.id = g.transactionId GROUP BY g.anchorId HAVING SUM(m.amountMinor) = :amountMinor)")
    suspend fun splitAnchorCandidates(amountMinor: Long, currency: String): List<TransactionEntity>

    @androidx.room.Transaction
    suspend fun importDrafts(entities: List<TransactionEntity>, onProgress: suspend (Int) -> Unit = {}): Int =
        importDraftIds(entities, onProgress).size

    @androidx.room.Transaction
    suspend fun importDraftIds(entities: List<TransactionEntity>, onProgress: suspend (Int) -> Unit = {},
                               onInserted: suspend (index: Int, id: Long) -> Unit = { _, _ -> }): List<Long> {
        onProgress(0)
        fun TransactionEntity.draft() = copy(id = 0, captureId = null, status = "NEEDS_REVIEW", revision = 0)
        // ponytail: dedupe loads the ledger into memory; persist import fingerprints if large ledgers make this costly.
        val known = all().map { it.draft() }.toMutableSet()
        val withoutIdentifiers = known.map { it.copy(identifiers = null) }.toMutableSet()
        val insertedIds = mutableListOf<Long>()
        entities.forEachIndexed { index, entity ->
            val draft = try {
                require(entity.title.isNotBlank() && entity.amountMinor > 0 && ph.notifly.domain.model.Currencies.isSupported(entity.currency))
                require(entity.type in listOf("INCOME", "EXPENSE", "TRANSFER") && entity.category.isNotBlank())
                validated(entity.draft(), importing = true)
            } catch (e: IllegalArgumentException) {
                // Name the row and keep only our own validation text; never echo cell contents.
                val reason = e.message?.takeIf { it != "Failed requirement." } ?: "Check its fields."
                throw IllegalArgumentException("Transaction ${index + 1} of ${entities.size} can't be imported. $reason", e)
            }
            val fingerprint = draft.draft()
            val fresh = if (decodeIdentifiers(draft.identifiers).duplicateReferences().isEmpty())
                withoutIdentifiers.add(fingerprint.copy(identifiers = null)) else known.add(fingerprint)
            if (fresh) {
                insertedIds += saveLocally(draft, importing = true).also { onInserted(index, it) }
                known.add(fingerprint)
                withoutIdentifiers.add(fingerprint.copy(identifiers = null))
            }
            onProgress(index + 1)
        }
        return insertedIds
    }

    @Insert suspend fun insertImportBatch(batch: ImportBatchEntity): Long
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertImportBatchRows(rows: List<ImportBatchRowEntity>)
    @Query("SELECT transactionId FROM import_batch_rows WHERE batchId = :batchId") suspend fun importBatchTransactionIds(batchId: Long): List<Long>
    @Query("SELECT * FROM import_batches ORDER BY id DESC LIMIT 1") fun observeLatestImportBatch(): Flow<ImportBatchEntity?>
    @Query("SELECT COUNT(*) FROM import_batch_rows WHERE batchId = :batchId") fun observeImportBatchRows(batchId: Long): Flow<Int>
    @Query("DELETE FROM import_batches WHERE id = :batchId") suspend fun deleteImportBatch(batchId: Long)
    @Query("SELECT * FROM csv_column_mappings ORDER BY name COLLATE NOCASE") fun observeColumnMappings(): Flow<List<CsvColumnMappingEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putColumnMapping(mapping: CsvColumnMappingEntity)
    @Query("DELETE FROM csv_column_mappings WHERE name = :name") suspend fun deleteColumnMapping(name: String)

    /** Adds the drafts as one batch, then fills missing references on existing rows. Existing amounts, status, account and title never change. */
    @androidx.room.Transaction
    suspend fun importBatch(entities: List<TransactionEntity>, enrich: Map<Long, List<NotificationIdentifier>>, nowMillis: Long,
        onProgress: suspend (Int) -> Unit = {}, tags: List<List<String>> = emptyList()): Triple<Long, Int, Int> {
        val ids = importDraftIds(entities, onProgress) { index, id ->
            val names = tags.getOrNull(index).orEmpty()
            val tagIds = try { names.map { tagNamed(it) } } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("Transaction ${index + 1} of ${entities.size} can't be imported. ${e.message}", e)
            }
            insertTransactionTags(tagIds.distinct().map { TransactionTagEntity(id, it) })
        }
        // A file whose rows were all skipped leaves no empty batch behind to undo.
        val batchId = if (ids.isEmpty()) 0L else insertImportBatch(ImportBatchEntity(importedAtMillis = nowMillis, insertedCount = ids.size))
            .also { insertImportBatchRows(ids.map { id -> ImportBatchRowEntity(id, it) }) }
        var enriched = 0
        enrich.forEach { (id, references) ->
            val row = byId(id) ?: return@forEach
            if (decodeIdentifiers(row.identifiers).duplicateReferences().isNotEmpty() || references.isEmpty()) return@forEach
            saveLocally(row.copy(identifiers = encodeIdentifiers(references)), importing = true)
            enriched++
        }
        return Triple(batchId, ids.size, enriched)
    }

    /** Removes only batch rows still untouched: needs review, never edited (revision 0) and unlinked. Others stay. Returns removed and kept. */
    @androidx.room.Transaction
    suspend fun undoImportBatch(batchId: Long): Pair<Int, Int> {
        var removed = 0
        val ids = importBatchTransactionIds(batchId)
        for (id in ids) {
            val row = byId(id) ?: continue
            val untouched = row.status == "NEEDS_REVIEW" && row.revision == 0L && try { requireUnlinked(id); sharedPaymentLinks(id) == 0 && billLinks(id) == 0 &&
                debtPaymentDirections(id).isEmpty() && debtDisbursementDirections(id).isEmpty() } catch (_: IllegalArgumentException) { false }
            if (untouched) { deleteLocally(id); removed++ }
        }
        deleteImportBatch(batchId)
        return removed to ids.size - removed
    }

    @Query("SELECT * FROM accounts WHERE id = :id") suspend fun accountById(id: Long): AccountEntity?
    @Query("SELECT * FROM categories WHERE id = :id") suspend fun categoryById(id: Long): CategoryEntity?
    @Query("SELECT * FROM categories WHERE nameKey = :key AND type = :type")
    suspend fun categoryByName(key: String, type: String): CategoryEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertCategory(category: CategoryEntity): Long
    @Query("SELECT d.direction FROM debt_payments p JOIN debts d ON d.id = p.debtId WHERE p.transactionId = :id")
    suspend fun debtPaymentDirections(id: Long): List<String>
    @Query("SELECT direction FROM debts WHERE disbursementTransactionId = :id")
    suspend fun debtDisbursementDirections(id: Long): List<String>

    @Query("SELECT COUNT(*) FROM bill_payments WHERE transactionId = :id")
    suspend fun billLinks(id: Long): Int
    @Query("SELECT * FROM todos WHERE kind = 'SPEND_COUNT'")
    suspend fun countingTodos(): List<TodoEntity>
    @Query("SELECT * FROM categories") suspend fun splitCategories(): List<CategoryEntity>

    @Query("SELECT * FROM merchant_rules") fun observeMerchantRules(): Flow<List<MerchantRuleEntity>>
    @Query("SELECT * FROM merchant_rules WHERE type = :type") suspend fun merchantRules(type: String): List<MerchantRuleEntity>
    @Query("SELECT * FROM merchant_rules WHERE pattern = :pattern AND `match` = :match AND type = :type AND sourceApp = ''")
    suspend fun merchantRule(pattern: String, match: String, type: String): MerchantRuleEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putMerchantRule(rule: MerchantRuleEntity): Long
    @Query("DELETE FROM merchant_rules WHERE id = :id") suspend fun deleteMerchantRule(id: Long)
    @Query("SELECT id FROM categories WHERE archived = 0 AND type = :type") suspend fun activeCategoryIds(type: String): List<Long>
    @Query("SELECT id FROM categories WHERE name = 'Other'") suspend fun otherCategoryIds(): List<Long>
    @Query("SELECT a.id FROM accounts a JOIN account_apps l ON l.accountId = a.id WHERE a.archived = 0 AND l.packageName = :sourceApp")
    suspend fun linkedAccountIds(sourceApp: String): List<Long>
    @Query("SELECT * FROM transactions WHERE type = :type AND status IN ('CONFIRMED', 'NEEDS_REVIEW')")
    suspend fun ruleCandidates(type: String): List<TransactionEntity>

    suspend fun learnMerchant(title: String, type: String, categoryId: Long?, nowMillis: Long) {
        val key = merchantKey(title) ?: return
        val existing = merchantRule(key, "EXACT", type)?.toDomain()
        val usable = categoryId?.takeIf { it !in otherCategoryIds() }
        learnStep(existing, key, TransactionType.valueOf(type), usable, nowMillis)?.let { putMerchantRule(it.toEntity()) }
    }

    suspend fun ruleCategoryId(title: String, type: String): Long? {
        if (type != "EXPENSE" && type != "INCOME") return null
        val rules = merchantRules(type).map { it.toDomain() }
        return (rules.matchFor(title, TransactionType.valueOf(type), activeCategoryIds(type).toSet()) as? RuleMatch.Found)?.rule?.categoryId
    }

    suspend fun ruleAccountId(title: String, type: String, sourceApp: String): Long? {
        if (type != "EXPENSE" && type != "INCOME") return null
        val rules = merchantRules(type).map { it.toDomain() }.filter { it.accountId != null }
        if (rules.isEmpty()) return null
        return rules.accountFor(title, TransactionType.valueOf(type), sourceApp, linkedAccountIds(sourceApp).toSet())
    }

    /** The rows of the purchase holding [id], anchor first; just that row when it isn't split. */
    suspend fun purchaseGroup(id: Long): List<TransactionEntity> =
        anchorOf(id)?.let { purchaseRows(it) } ?: listOfNotNull(byId(id))

    /**
     * Reallocates the purchase made of [expected] (anchor first) into [lines], mapping line N onto row N.
     * Extra lines add rows that copy the anchor's date, account, title and review status but none of its
     * capture identity; surplus rows are deleted. The total never changes. Stale input or any rule
     * violation throws before writing, and everything commits together.
     */
    @androidx.room.Transaction
    suspend fun allocateLocally(expected: List<ph.notifly.domain.model.Transaction>, lines: List<SplitLine>): List<Long> {
        val anchor = requireNotNull(expected.firstOrNull()) { "Nothing to split." }
        require(anchorOf(anchor.id).let { it == null || it == anchor.id }) { "Reopen the whole purchase before splitting it." }
        val current = purchaseGroup(anchor.id)
        require(current.map { it.toDomain() } == expected) { "Transaction changed. Reopen it before splitting." }
        require(expected.all { it.splitBlocker() == null }) { requireNotNull(expected.firstNotNullOfOrNull { it.splitBlocker() }) }
        val total = expected.sumOf { it.amountMinor }
        splitLineError(total, lines, minimum = if (expected.size > 1) 1 else 2)?.let { throw IllegalArgumentException(it) }
        require(expected.all { billLinks(it.id) == 0 && debtPaymentDirections(it.id).isEmpty() &&
            debtDisbursementDirections(it.id).isEmpty() }) { "Linked bill or debt transactions cannot be split." }
        val zone = TimeZone.currentSystemDefault()
        val categories = splitCategories().map { it.toDomain() }
        val counting = countingTodos().map { it.toDomain() }
        // A split's lines would each count as a purchase, so the proposed categories matter as well as the stored ones.
        val proposed = if (lines.size > 1) lines.map { line ->
            (expected.find { it.id == line.rowId } ?: anchor).copy(amountMinor = line.amountMinor, category = line.category, categoryId = line.categoryId)
        } else emptyList()
        require((expected + proposed).none { row ->
            val day = row.occurredAt.toLocalDateTime(zone).date
            counting.any { val progress = todoProgress(it, listOf(row), categories, day, zone); progress.counted.isNotEmpty() || progress.pending.isNotEmpty() }
        }) { "This purchase contributes to a count-based mission and cannot be split." }

        val kept = lines.mapNotNull { it.rowId }
        require(lines.first().rowId == anchor.id && kept.distinct().size == kept.size && kept.all { id -> current.any { it.id == id } }) {
            "Reopen the whole purchase before splitting it."
        }
        val edits = lines.mapNotNull { line -> current.find { it.id == line.rowId }?.let { it to line } }.filter { (row, line) ->
            row.amountMinor != line.amountMinor || row.category != line.category || row.categoryId != line.categoryId || row.note != line.note
        }
        val removed = current.filter { it.id !in kept }
        (edits.map { it.first } + removed).forEach { requireUnlinked(it.id) }
        val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
        // Validate as an edit of the anchor as stored now, so references it inherited while archived stay allowed
        // even when this same save moves the anchor to another category.
        val additions = lines.filter { it.rowId == null }.map { line ->
            val part = current.first().copy(id = 0, amountMinor = line.amountMinor, category = line.category, categoryId = line.categoryId,
                note = line.note, captureId = null, identifiers = null, sourceApp = null, fromApp = null, toApp = null,
                createdAtMillis = now, revision = 0)
            validated(part.copy(id = anchor.id)).copy(id = 0)
        }.iterator()
        edits.forEach { (row, line) ->
            saveLocally(row.copy(amountMinor = line.amountMinor, category = line.category, categoryId = line.categoryId, note = line.note), fromGroup = true)
        }
        removed.forEach { deleteRowLocally(it.id) }
        val ids = lines.map { line ->
            line.rowId ?: run {
                val child = additions.next()
                upsert(child).also { id -> if (child.status == "CONFIRMED") enqueue(PendingChangeEntity(transactionId = id, operation = "UPSERT")) }
            }
        }
        clearPurchaseLines(anchor.id)
        if (ids.size > 1) insertPurchaseLines(ids.map { PurchaseLineEntity(it, anchor.id) })
        return ids
    }

    suspend fun categoryForName(name: String, type: String): CategoryEntity {
        val key = name.trim().lowercase()
        categoryByName(key, type)?.let { return it }
        insertCategory(CategoryEntity(name = name.trim(), nameKey = key, type = type))
        return requireNotNull(categoryByName(key, type))
    }

    /** [importing] lets drafts keep an archived category, as edits of existing rows may; imports restore history. */
    suspend fun validated(entity: TransactionEntity, importing: Boolean = false, restoring: Boolean = false): TransactionEntity {
        require(entity.title.isNotBlank() && entity.amountMinor > 0 && ph.notifly.domain.model.Currencies.isSupported(entity.currency))
        require(entity.type in listOf("INCOME", "EXPENSE", "TRANSFER"))
        require(entity.feeMinor >= 0 && entity.amountMinor <= Long.MAX_VALUE - entity.feeMinor)
        require(entity.type == "TRANSFER" || entity.feeMinor == 0L)
        require(entity.status in listOf("CONFIRMED", "NEEDS_REVIEW", "DUPLICATE"))
        val previous = (if (entity.id != 0L) byId(entity.id) else null) ?: entity.takeIf { restoring }
        if (previous != null && (previous.type != entity.type || previous.status != entity.status || previous.amountMinor != entity.amountMinor || previous.currency != entity.currency)) {
            requireUnlinked(entity.id)
            require(sharedPaymentLinks(entity.id) == 0) { "Unlink this shared payment before changing its amount, type or status." }
        }
        if (previous != null && previous.type != entity.type) {
            val linked = debtPaymentDirections(entity.id).any { ph.notifly.domain.model.DebtDirection.valueOf(it).paymentType.name != entity.type } ||
                debtDisbursementDirections(entity.id).any { ph.notifly.domain.model.DebtDirection.valueOf(it).disbursementType.name != entity.type }
            require(!linked) { "This transaction is tied to a debt. Unlink it before changing its type." }
        }
        val account = requireNotNull(accountById(entity.accountId)) { "Choose an account." }
        require(!account.archived || previous?.accountId == account.id) { "Choose an active account." }
        require(entity.currency == account.currency) { "This account is in ${account.currency}. A transaction must use its account's currency." }
        if (entity.type == "TRANSFER") {
            val to = requireNotNull(entity.toAccountId?.let { accountById(it) }) { "Choose a destination account." }
            require(to.id != account.id) { "From and To accounts must differ." }
            require(to.currency == account.currency) { "Transfers between accounts in different currencies aren't supported yet." }
            require(!to.archived || previous?.toAccountId == to.id)
            // A transfer between the user's own accounts is already processed, so it is never awaiting review.
            return entity.copy(category = "Transfer", categoryId = null,
                status = if (entity.status == "DUPLICATE") "DUPLICATE" else "CONFIRMED")
        }
        require(entity.toAccountId == null)
        val category = if (entity.categoryId != null) requireNotNull(categoryById(entity.categoryId)) { "Choose an existing category." }
            else categoryForName(entity.category, entity.type)
        require(category != null && category.type == entity.type)
        require(!category.archived || importing || previous?.categoryId == category.id) { "Choose an active category." }
        return entity.copy(category = category.name, categoryId = category.id)
    }

    @Upsert
    suspend fun upsertRow(entity: TransactionEntity): Long

    @androidx.room.Transaction
    suspend fun upsert(entity: TransactionEntity): Long {
        val previous = entity.id.takeIf { it != 0L }?.let { byId(it) }
        if (previous == null || previous.financialEvidence() != entity.financialEvidence()) {
            previous?.let { invalidateEvidence(it) }
            invalidateEvidence(entity)
        }
        val revision = when {
            previous != null -> MathSafeRevision.next(previous.revision)
            entity.id != 0L -> MathSafeRevision.next(entity.revision)
            else -> 0
        }
        return upsertRow(entity.copy(revision = revision))
    }

    suspend fun invalidateEvidence(entity: TransactionEntity) {
        invalidateReconciliations(entity.accountId, entity.occurredAtMillis)
        if (entity.type == "TRANSFER") entity.toAccountId?.let { invalidateReconciliations(it, entity.occurredAtMillis) }
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExactRow(entity: TransactionEntity): Long

    @androidx.room.Transaction
    suspend fun insertExact(entity: TransactionEntity): Long {
        invalidateEvidence(entity)
        return insertExactRow(entity.copy(revision = MathSafeRevision.next(entity.revision)))
    }

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteRow(id: Long)

    @androidx.room.Transaction
    suspend fun delete(id: Long) {
        byId(id)?.let { invalidateEvidence(it) }
        deleteRow(id)
    }

    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun enqueue(change: PendingChangeEntity)

    @Query("SELECT * FROM pending_changes ORDER BY id")
    suspend fun pendingChanges(): List<PendingChangeEntity>

    @Query("SELECT COUNT(*) FROM pending_changes")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT * FROM pending_changes ORDER BY id")
    fun observePendingChanges(): Flow<List<PendingChangeEntity>>

    @Query("DELETE FROM pending_changes WHERE id = :changeId")
    suspend fun acknowledge(changeId: Long)

    /**
     * Saves a row and replaces its pending sync operation when its confirmation state requires one.
     *
     * @throws IllegalArgumentException if the title is blank or the amount is not positive.
     */
    @androidx.room.Transaction
    suspend fun saveLocally(entity: TransactionEntity, importing: Boolean = false, fromGroup: Boolean = false): Long {
        require(entity.title.isNotBlank() && entity.amountMinor > 0)
        val previous = if (entity.id != 0L) byId(entity.id) else null
        val inSplit = !fromGroup && previous != null && anchorOf(previous.id) != null
        if (inSplit) {
            require(previous!!.amountMinor == entity.amountMinor && previous.type == entity.type && previous.currency == entity.currency) {
                "Change the amounts of a split purchase with Edit split."
            }
            require(entity.todoId == null && entity.toAccountId == null) { "A split purchase can't be tagged to a mission or turned into a transfer." }
        }
        val matches = duplicateGroupFor(previous ?: entity)
        val candidate = if (previous == null && matches.any { entity.toDomain().hasDuplicateReference(it.copy(amountMinor = purchaseTotal(it.id) ?: it.amountMinor).toDomain()) })
            entity.copy(status = "DUPLICATE") else entity
        val valid = validated(candidate, importing)
        require(previous == null || previous.status == "CONFIRMED" || valid.status != "CONFIRMED" ||
            !matches.map { it.toDomain() }.requiresDuplicateResolution()) {
            "Choose which duplicate transaction to keep before confirming."
        }
        require(previous?.status != "DUPLICATE" || valid.status == "DUPLICATE") {
            "Choose which duplicate transaction to keep before confirming."
        }
        val inserted = upsert(valid)
        val id = if (entity.id == 0L) inserted else entity.id
        // Confirmations and category corrections train merchant rules; unrelated edits of confirmed rows don't.
        if (!importing && valid.status == "CONFIRMED" && valid.type in listOf("EXPENSE", "INCOME") &&
            (previous == null || previous.status != "CONFIRMED" || previous.categoryId != valid.categoryId || previous.title != valid.title)) {
            learnMerchant(valid.title, valid.type, valid.categoryId, kotlin.time.Clock.System.now().toEpochMilliseconds())
        }
        if (valid.status == "CONFIRMED") enqueue(PendingChangeEntity(transactionId = id, operation = "UPSERT"))
        else if (previous?.status == "CONFIRMED") enqueue(PendingChangeEntity(transactionId = id, operation = "DELETE"))
        // Every line of a split purchase shares one status, date, account and title.
        if (inSplit && (previous!!.status != valid.status || previous.occurredAtMillis != valid.occurredAtMillis ||
                previous.accountId != valid.accountId || previous.title != valid.title)) {
            purchaseGroup(id).filter { it.id != id }.forEach {
                saveLocally(it.copy(status = valid.status, occurredAtMillis = valid.occurredAtMillis, accountId = valid.accountId, title = valid.title), fromGroup = true)
            }
        }
        return id
    }

    /** Called only after the repository has checked the inspected group inside its writer transaction. */
    suspend fun retainDuplicate(entity: TransactionEntity): Long {
        val valid = validated(entity.copy(status = "CONFIRMED"))
        upsert(valid)
        enqueue(PendingChangeEntity(transactionId = entity.id, operation = "UPSERT"))
        // A split purchase's other lines follow the retained anchor's status.
        purchaseGroup(entity.id).filter { it.id != entity.id }.forEach { saveLocally(it.copy(status = "CONFIRMED"), fromGroup = true) }
        return entity.id
    }

    /** Deletes an existing row and queues deletion only if it was confirmed; missing IDs are ignored. */
    @androidx.room.Transaction
    suspend fun deleteLocally(id: Long) {
        val group = anchorOf(id)?.let { purchaseRows(it).map { row -> row.id } } ?: listOf(id)
        group.forEach { deleteRowLocally(it) }
    }

    suspend fun deleteRowLocally(id: Long) {
        val previous = byId(id) ?: return
        requireUnlinked(id)
        require(sharedPaymentLinks(id) == 0) { "Unlink this shared payment before deleting it." }
        removeExclusionsForTransaction(id)
        removeTagsForTransaction(id)
        delete(id)
        if (previous.status == "CONFIRMED") enqueue(PendingChangeEntity(transactionId = id, operation = "DELETE"))
    }

    /** CONFIRMED only — callers must never include NEEDS_REVIEW here. */
    @Query(
        """
        SELECT COALESCE(SUM(CASE WHEN type = 'INCOME' THEN amountMinor
                                  WHEN type = 'EXPENSE' THEN -amountMinor
                                  WHEN type = 'TRANSFER' THEN -feeMinor
                                  ELSE 0 END), 0)
        FROM transactions
        WHERE status = 'CONFIRMED' AND currency = 'PHP'
        """
    )
    fun observeConfirmedNetMinor(): Flow<Long>
}
