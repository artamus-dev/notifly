package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.disbursementType
import ph.notifly.domain.model.paymentType

@Dao
interface DebtDao {
    @Query("SELECT COUNT(*) FROM purchase_shares WHERE purchaseId = :id") suspend fun sharesForPurchase(id: Long): Int
    @Query("SELECT COUNT(*) FROM purchase_refunds WHERE purchaseId = :id") suspend fun refundsForPurchase(id: Long): Int
    @Query("SELECT COUNT(*) FROM purchase_shares WHERE debtId = :id") suspend fun purchaseShares(id: Long): Int
    @Query("SELECT * FROM purchase_shares WHERE debtId = :id") suspend fun shareForDebt(id: Long): PurchaseShareEntity?
    @Query("SELECT * FROM purchase_refunds WHERE purchaseId = :id") suspend fun shareRefunds(id: Long): List<PurchaseRefundEntity>
    @Query("DELETE FROM purchase_shares WHERE debtId = :id") suspend fun deleteShare(id: Long)
    @Query("SELECT COUNT(*) FROM purchase_refunds WHERE refundTransactionId = :id") suspend fun purchaseRefunds(id: Long): Int
    @Query("SELECT * FROM debts ORDER BY createdAtMillis") fun observeDebts(): Flow<List<DebtEntity>>
    @Query("SELECT * FROM debt_payments ORDER BY linkedAtMillis") fun observePayments(): Flow<List<DebtPaymentEntity>>
    @Query("SELECT * FROM debts WHERE id = :id") suspend fun byId(id: Long): DebtEntity?
    @Query("SELECT * FROM debts WHERE disbursementTransactionId = :id") suspend fun disbursementsFor(id: Long): List<DebtEntity>
    @Query("SELECT * FROM debt_payments WHERE transactionId = :id") suspend fun paymentsForTransaction(id: Long): List<DebtPaymentEntity>
    @Query("SELECT * FROM debt_payments WHERE debtId = :id ORDER BY id") suspend fun paymentsForDebt(id: Long): List<DebtPaymentEntity>
    @Query("SELECT * FROM debt_payments WHERE id = :id") suspend fun paymentById(id: Long): DebtPaymentEntity?
    @Query("SELECT * FROM transactions WHERE id = :id") suspend fun transaction(id: Long): TransactionEntity?
    @Query("SELECT COUNT(*) FROM debt_payments WHERE transactionId = :id") suspend fun paymentLinks(id: Long): Int
    @Query("SELECT COUNT(*) FROM debts WHERE disbursementTransactionId = :id AND id != :excluding") suspend fun disbursementLinks(id: Long, excluding: Long): Int
    @Query("SELECT COUNT(*) FROM debt_payments WHERE debtId = :id") suspend fun linkedPayments(id: Long): Int
    @Query("SELECT type FROM accounts WHERE id = :id") suspend fun accountType(id: Long): String?
    @Upsert suspend fun upsert(debt: DebtEntity): Long
    @Insert suspend fun insertPayment(payment: DebtPaymentEntity): Long
    @Query("DELETE FROM debts WHERE id = :id") suspend fun deleteRow(id: Long)
    @androidx.room.Transaction suspend fun delete(id: Long) {
        val share = shareForDebt(id)
        if (share != null) {
            require(linkedPayments(id) == 0 && shareRefunds(share.purchaseId).all { it.friendMinor == 0L }) { "Unlink the shared payments and friend refunds first." }
            deleteShare(id)
        }
        deleteRow(id)
    }
    @Query("DELETE FROM debt_payments WHERE transactionId = :id") suspend fun unlinkRow(id: Long)
    @androidx.room.Transaction suspend fun unlink(id: Long) {
        val link = paymentsForTransaction(id).firstOrNull() ?: return
        if (shareForDebt(link.debtId) != null && transaction(id)?.type == "INCOME") {
            require(paymentsForDebt(link.debtId).none { transaction(it.transactionId)?.type == "EXPENSE" }) { "Unlink return payments first." }
        }
        unlinkRow(id)
    }
    @Query("UPDATE debts SET remindedForDay = :day WHERE id = :id") suspend fun markReminded(id: Long, day: Long)

    /**
     * Upserts the debt after checking its disbursement transaction exists, matches the direction, and is
     * not tied to another debt, and that a card plan names a card and has no linked payments. Returns the
     * row ID. Storage failures propagate.
     *
     * @throws IllegalArgumentException when the disbursement or card is not allowed.
     */
    @androidx.room.Transaction
    suspend fun save(debt: DebtEntity): Long {
        val previous = if (debt.id != 0L) byId(debt.id) else null
        require(previous == null || purchaseShares(debt.id) == 0 ||
            (previous.direction == debt.direction && previous.kind == debt.kind && previous.principalMinor == debt.principalMinor &&
                previous.totalPayableMinor == debt.totalPayableMinor && previous.paidBeforeMinor == debt.paidBeforeMinor &&
                previous.disbursementTransactionId == debt.disbursementTransactionId && previous.cardAccountId == debt.cardAccountId &&
                previous.feeMinor == debt.feeMinor && previous.feeUpfront == debt.feeUpfront)) { "Shared purchase amounts cannot be edited here." }
        require(previous == null || previous.direction == debt.direction || linkedPayments(debt.id) == 0) {
            "Unlink this debt's payments before changing its direction."
        }
        debt.cardAccountId?.let { id ->
            require(accountType(id) == "CARD") { "Choose a card account." }
            require(debt.id == 0L || linkedPayments(debt.id) == 0) { "Unlink this debt's payments before billing it to a card." }
        }
        debt.disbursementTransactionId?.let { id ->
            val row = requireNotNull(transaction(id)) { "That transaction no longer exists." }
            require(row.type == DebtDirection.valueOf(debt.direction).disbursementType.name) { "Choose a ${DebtDirection.valueOf(debt.direction).disbursementType.name.lowercase()} transaction." }
            require(paymentLinks(id) == 0 && disbursementLinks(id, debt.id) == 0) { "That transaction is already tied to a debt." }
        }
        return upsert(debt)
    }

    /**
     * Inserts a payment link after checking both rows exist, the type fits the direction, and the
     * transaction is not tied to any debt. [linkedAtMillis] is milliseconds since the Unix epoch.
     * [creditedMinor] must be within the transaction amount; crediting all of it is stored as null.
     *
     * @throws IllegalArgumentException when the link is not allowed.
     */
    @androidx.room.Transaction
    suspend fun link(debtId: Long, transactionId: Long, linkedAtMillis: Long, creditedMinor: Long? = null): Long {
        val debt = requireNotNull(byId(debtId)) { "That debt no longer exists." }
        val row = requireNotNull(transaction(transactionId)) { "That transaction no longer exists." }
        require(debt.cardAccountId == null) { "This plan is billed to a card. Pay the card instead of linking payments." }
        val type = DebtDirection.valueOf(debt.direction).paymentType
        require(row.type == type.name) { "Choose ${if (type.name == "EXPENSE") "an expense" else "an income"} transaction." }
        require(paymentLinks(transactionId) == 0 && disbursementLinks(transactionId, 0) == 0 && purchaseRefunds(transactionId) == 0) { "That transaction is already tied to a debt." }
        require(creditedMinor == null || creditedMinor in 1..row.amountMinor) { "Enter an amount above zero, up to the transaction amount." }
        shareForDebt(debtId)?.let { share ->
            val purchase = requireNotNull(transaction(share.purchaseId)) { "Purchase no longer exists." }
            require(row.status == "CONFIRMED" && row.currency == purchase.currency) { "Choose confirmed income in the purchase currency." }
            var remaining = share.shareMinor
            shareRefunds(share.purchaseId).forEach { remaining -= it.friendMinor }
            paymentsForDebt(debtId).forEach { payment ->
                val existing = transaction(payment.transactionId)
                if (existing != null && existing.status == "CONFIRMED") {
                    val amount = minOf(payment.creditedMinor ?: existing.amountMinor, existing.amountMinor)
                    remaining += if (existing.type == "EXPENSE") amount else -amount
                }
            }
            require((creditedMinor ?: row.amountMinor) <= remaining) { "Payment exceeds the remaining shared amount." }
        }
        return insertPayment(DebtPaymentEntity(debtId = debtId, transactionId = transactionId, linkedAtMillis = linkedAtMillis,
            creditedMinor = creditedMinor?.takeIf { it < row.amountMinor }))
    }

    @androidx.room.Transaction
    suspend fun linkSharedReturn(debtId: Long, transactionId: Long, linkedAtMillis: Long, creditedMinor: Long?): Long {
        val debt = requireNotNull(byId(debtId)) { "Debt no longer exists." }
        val share = requireNotNull(shareForDebt(debtId)) { "This is not a shared purchase." }
        val row = requireNotNull(transaction(transactionId)) { "Transaction no longer exists." }
        val purchase = requireNotNull(transaction(share.purchaseId)) { "Purchase no longer exists." }
        require(sharesForPurchase(transactionId) == 0 && refundsForPurchase(transactionId) == 0) { "Remove this purchase's share and refund links first." }
        require(row.type == "EXPENSE" && row.status == "CONFIRMED" && row.currency == purchase.currency) { "Choose a confirmed expense in the purchase currency." }
        require(paymentLinks(transactionId) == 0 && disbursementLinks(transactionId, 0) == 0 && purchaseRefunds(transactionId) == 0) { "That transaction is already linked." }
        val amount = creditedMinor ?: row.amountMinor
        require(amount in 1..row.amountMinor) { "Enter an amount above zero, up to the transaction amount." }
        var balance = -debt.totalPayableMinor
        shareRefunds(share.purchaseId).forEach { balance += it.friendMinor }
        paymentsForDebt(debtId).forEach { link ->
            val payment = transaction(link.transactionId)
            if (payment != null && payment.status == "CONFIRMED") {
                val credit = minOf(link.creditedMinor ?: payment.amountMinor, payment.amountMinor)
                balance += if (payment.type == "INCOME") credit else -credit
            }
        }
        require(amount <= balance) { "Return exceeds the amount owed to this person." }
        return insertPayment(DebtPaymentEntity(debtId = debtId, transactionId = transactionId, linkedAtMillis = linkedAtMillis,
            creditedMinor = creditedMinor?.takeIf { it < row.amountMinor }))
    }

    @Query("UPDATE debt_payments SET creditedMinor = :creditedMinor WHERE transactionId = :transactionId")
    suspend fun updateCredit(transactionId: Long, creditedMinor: Long?): Int

    /**
     * Changes how much of a linked payment counts toward its debt, with the same bounds as [link].
     *
     * @throws IllegalArgumentException when the payment is no longer linked or the amount is out of bounds.
     */
    @androidx.room.Transaction
    suspend fun setCredit(transactionId: Long, creditedMinor: Long?) {
        val row = requireNotNull(transaction(transactionId)) { "That transaction no longer exists." }
        val link = paymentsForTransaction(transactionId).firstOrNull()
        require(link == null || shareForDebt(link.debtId) == null) { "Unlink and relink shared payments to change their amount." }
        require(creditedMinor == null || creditedMinor in 1..row.amountMinor) { "Enter an amount above zero, up to the transaction amount." }
        require(updateCredit(transactionId, creditedMinor?.takeIf { it < row.amountMinor }) == 1) { "That payment is no longer linked." }
    }
}
