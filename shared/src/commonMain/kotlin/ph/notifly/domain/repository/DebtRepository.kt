package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Debt
import ph.notifly.domain.model.DebtPayment

interface DebtRepository {
    fun observeDebts(): Flow<List<Debt>>
    fun observePayments(): Flow<List<DebtPayment>>
    /** Returns the debt, or null if it no longer exists. */
    suspend fun byId(id: Long): Debt?
    /**
     * Saves a debt and returns its ID; zero requests a new ID. Storage failures propagate.
     *
     * @throws IllegalArgumentException with a message for the user when a field is invalid, or when
     * the disbursement transaction is missing, of the wrong type, or already tied to a debt.
     */
    suspend fun save(debt: Debt): Long
    /** Deletes the debt and its links, leaving the transactions intact; missing IDs are ignored. */
    suspend fun delete(id: Long)
    /**
     * Links a payment transaction to a debt and returns the link ID. Does not create or confirm the
     * transaction: one still in review stays pending until the user confirms it.
     *
     * @throws IllegalArgumentException if either row is missing, the transaction type does not match
     * the debt's direction, or the transaction is already tied to a debt.
     */
    suspend fun link(debtId: Long, transactionId: Long): Long
    /** Removes a payment link; the transaction is untouched. Missing IDs are ignored. */
    suspend fun unlink(transactionId: Long)
    /** Records the due date already notified, so reminders can suppress that installment; missing IDs are ignored. */
    suspend fun markReminded(id: Long, due: LocalDate)
}
