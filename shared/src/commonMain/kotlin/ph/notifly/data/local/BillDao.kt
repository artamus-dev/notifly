package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate

@Dao
interface BillDao {
    @Query("SELECT * FROM bills ORDER BY startsOnDay, name COLLATE NOCASE") fun observeBills(): Flow<List<BillEntity>>
    @Query("SELECT * FROM bill_payments ORDER BY dueOnDay") fun observePayments(): Flow<List<BillPaymentEntity>>
    @Query("SELECT * FROM bills WHERE id = :id") suspend fun byId(id: Long): BillEntity?
    @Query("SELECT * FROM bill_payments WHERE id = :id") suspend fun paymentById(id: Long): BillPaymentEntity?
    @Query("SELECT * FROM bill_payments WHERE billId = :id") suspend fun paymentsFor(id: Long): List<BillPaymentEntity>
    @Query("SELECT status FROM transactions WHERE id = :id") suspend fun transactionStatus(id: Long): String?
    /** Returns one other confirmed bill with an exact app match and a case-insensitive name match, or null. */
    @Query("SELECT * FROM bills WHERE status = 'CONFIRMED' AND id != :excluding AND sourceApp = :sourceApp AND name = :name COLLATE NOCASE AND (repeats != 'ONCE' OR startsOnDay = :startsOnDay) LIMIT 1")
    suspend fun activeFrom(sourceApp: String, name: String, excluding: Long, startsOnDay: Long): BillEntity?
    /** Counts bills of any status matching the app, case-insensitive name, and start date in epoch days. */
    @Query("SELECT COUNT(*) FROM bills WHERE sourceApp = :sourceApp AND name = :name COLLATE NOCASE AND startsOnDay = :day")
    suspend fun duplicates(sourceApp: String, name: String, day: Long): Int
    /** Counts bills from the app with the case-insensitive name that a debt replaced. */
    @Query("SELECT COUNT(*) FROM bills WHERE replacedByDebtId IS NOT NULL AND sourceApp = :sourceApp AND name = :name COLLATE NOCASE")
    suspend fun replacedFrom(sourceApp: String, name: String): Int
    @Upsert suspend fun upsert(bill: BillEntity): Long
    @Insert suspend fun insertPayment(payment: BillPaymentEntity): Long
    @Query("DELETE FROM bills WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM bill_payments WHERE id = :id") suspend fun deletePayment(id: Long)
    @Query("UPDATE bills SET settled = :settled WHERE id = :id") suspend fun setSettled(id: Long, settled: Int)
    @Query("UPDATE bills SET status = 'CONFIRMED' WHERE id = :id") suspend fun markConfirmed(id: Long)
    @Query("UPDATE bills SET remindedForDay = :day WHERE id = :id") suspend fun markReminded(id: Long, day: Long)
    @Query("UPDATE bills SET replacedByDebtId = :debtId WHERE id = :id AND replacedByDebtId IS NULL AND status = 'CONFIRMED'")
    suspend fun markReplaced(id: Long, debtId: Long): Int

    /**
     * Confirms the bill or merges its amount into a matching confirmed bill, clearing the reminder marker.
     * A merge preserves the existing schedule and deletes the draft; a missing ID does nothing. Storage failures propagate.
     * @throws IllegalArgumentException when a changed schedule starts on or before a recorded payment or skip.
     */
    @androidx.room.Transaction
    suspend fun save(bill: BillEntity): Long {
        val previous = if (bill.id != 0L) byId(bill.id) else null
        val rescheduled = previous != null && previous.toDomain().scheduleDiffers(bill.toDomain())
        if (rescheduled) ph.notifly.domain.model.requireScheduleAfterHistory(previous!!.toDomain(), bill.toDomain(),
            paymentsFor(bill.id).maxOfOrNull { it.dueOnDay }?.let(LocalDate::fromEpochDays))
        val id = upsert(bill)
        if (rescheduled) setSettled(bill.id, contiguousSettled(bill.id, bill.toDomain()))
        return id
    }

    @androidx.room.Transaction
    suspend fun confirm(id: Long) {
        val draft = byId(id) ?: return
        val existing = draft.sourceApp?.let { activeFrom(it, draft.name, id, draft.startsOnDay) }
        if (existing == null) { markConfirmed(id); return }
        val updated = existing.copy(amountMinor = draft.amountMinor, remindedForDay = null)
        save(updated)
        delete(id)
    }

    /**
     * Upserts the supplied row unless its nonnull app, case-insensitive name, and start date already exist.
     * A bill replaced by a debt also counts as a duplicate for any start date.
     * Returns false for a duplicate; null app names bypass deduplication. Status is preserved; storage failures propagate.
     */
    @androidx.room.Transaction
    suspend fun recordDetected(bill: BillEntity): Boolean {
        val source = bill.sourceApp
        if (source != null && (duplicates(source, bill.name, bill.startsOnDay) > 0 || replacedFrom(source, bill.name) > 0)) return false
        upsert(bill)
        return true
    }

    /**
    * Records the supplied unrecorded occurrence at or after the settled count, then recomputes that count.
    * A null [transactionId] records a skip; [settledAtMillis] is milliseconds since the Unix epoch.
    * Returns the payment ID, or -1 when the bill is missing or [dueOn] is not an available occurrence.
    * Storage, row-conversion, and date arithmetic failures propagate.
     */
    @androidx.room.Transaction
    suspend fun settle(billId: Long, dueOn: LocalDate, transactionId: Long?, settledAtMillis: Long): Long {
        require(transactionId == null || transactionStatus(transactionId) != "DUPLICATE") {
            "Resolve this duplicate group before linking a bill payment."
        }
        val bill = byId(billId)?.toDomain() ?: return -1
        val paymentDays = paymentsFor(billId).map { it.dueOnDay }.toSet()
        val index = if (bill.repeat == ph.notifly.domain.model.BillRepeat.ONCE) {
            0.takeIf { bill.occurrence(0) == dueOn }
        } else generateSequence(bill.settled) { it + 1 }
            .takeWhile { bill.occurrence(it) <= dueOn }
            .firstOrNull { bill.occurrence(it) == dueOn }
        if (index == null || dueOn.toEpochDays() in paymentDays) return -1
        val id = insertPayment(BillPaymentEntity(billId = billId, dueOnDay = dueOn.toEpochDays(), transactionId = transactionId, settledAtMillis = settledAtMillis))
        setSettled(billId, contiguousSettled(billId, bill))
        return id
    }

    /**
     * Removes a payment or skip and recomputes the bill's contiguous settled count.
     * Missing payments do nothing; linked transactions are untouched. Storage and date arithmetic failures propagate.
     */
    @androidx.room.Transaction
    suspend fun unsettle(paymentId: Long) {
        val payment = paymentById(paymentId) ?: return
        deletePayment(paymentId)
        byId(payment.billId)?.let { bill ->
            setSettled(bill.id, contiguousSettled(bill.id, bill.toDomain()))
        }
    }

    /**
     * Removes every payment linked to the transaction and recomputes affected bills' settled counts.
     * Does not delete the transaction itself. Storage and date arithmetic failures propagate.
     */
    @androidx.room.Transaction
    suspend fun transactionDeleted(transactionId: Long) {
        val affected = paymentsForTransaction(transactionId)
        affected.forEach { payment ->
            deletePayment(payment.id)
            byId(payment.billId)?.let { bill -> setSettled(bill.id, contiguousSettled(bill.id, bill.toDomain())) }
        }
    }

    @Query("SELECT suggestionKey FROM recurring_dismissals") fun observeDismissedSuggestions(): Flow<List<String>>
    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE) suspend fun dismissSuggestion(row: RecurringDismissalEntity)
    @Query("DELETE FROM recurring_dismissals WHERE suggestionKey = :key") suspend fun restoreSuggestion(key: String)

    @Query("SELECT * FROM bill_payments WHERE transactionId = :id") suspend fun paymentsForTransaction(id: Long): List<BillPaymentEntity>

    /**
     * Counts consecutive occurrences with a payment or skip, starting at the supplied bill's anchor.
     * Stops at the first gap; a one-time bill yields zero or one. Storage and date arithmetic failures propagate.
     */
    suspend fun contiguousSettled(id: Long, bill: ph.notifly.domain.model.Bill): Int {
        val dates = paymentsFor(id).map { it.dueOnDay }.toSet()
        if (bill.repeat == ph.notifly.domain.model.BillRepeat.ONCE) return if (bill.startsOn.toEpochDays() in dates) 1 else 0
        return generateSequence(0) { it + 1 }.takeWhile { bill.occurrence(it).toEpochDays() in dates }.count()
    }
}
