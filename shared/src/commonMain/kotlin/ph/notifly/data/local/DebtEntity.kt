package ph.notifly.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.BillRepeat
import ph.notifly.domain.model.Debt
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtKind
import ph.notifly.domain.model.DebtPayment
import kotlin.time.Instant

// Deleting a transaction clears its disbursement link here, so no delete path has to remember debts.
@Entity(tableName = "debts", indices = [Index(value = ["disbursementTransactionId"], unique = true)], foreignKeys = [
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["disbursementTransactionId"], onDelete = ForeignKey.SET_NULL)])
data class DebtEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val counterparty: String,
    val direction: String,
    val kind: String,
    val principalMinor: Long,
    val totalPayableMinor: Long,
    val paidBeforeMinor: Long,
    val installmentMinor: Long?,
    val installmentCount: Int?,
    val repeats: String?,
    val firstDueDay: Long?,
    val disbursementTransactionId: Long?,
    val note: String,
    val paidOffAtMillis: Long?,
    val remindedForDay: Long?,
    val createdAtMillis: Long,
    val feeMinor: Long = 0,
    val feeUpfront: Boolean = false,
    /** No foreign key: a card with transactions is archived, not deleted, and a plan keeps billing by date regardless. */
    val cardAccountId: Long? = null,
)

// Deleting a transaction deletes its payment link here, so remaining balances never count a vanished payment.
@Entity(tableName = "debt_payments", indices = [Index("debtId"), Index(value = ["transactionId"], unique = true)], foreignKeys = [
    ForeignKey(entity = DebtEntity::class, parentColumns = ["id"], childColumns = ["debtId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["transactionId"], onDelete = ForeignKey.CASCADE)])
data class DebtPaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val debtId: Long,
    val transactionId: Long,
    val linkedAtMillis: Long,
    val creditedMinor: Long? = null,
)

/**
 * Restores dates and timestamps from epoch days and milliseconds.
 *
 * @throws IllegalArgumentException if a stored enum name or date is invalid.
 */
fun DebtEntity.toDomain() = Debt(id, name, counterparty, DebtDirection.valueOf(direction), DebtKind.valueOf(kind),
    principalMinor, totalPayableMinor, paidBeforeMinor, installmentMinor, installmentCount, repeats?.let(BillRepeat::valueOf),
    firstDueDay?.let(LocalDate::fromEpochDays), disbursementTransactionId, note, feeMinor, feeUpfront,
    paidOffAtMillis?.let(Instant::fromEpochMilliseconds), remindedForDay?.let(LocalDate::fromEpochDays),
    Instant.fromEpochMilliseconds(createdAtMillis), cardAccountId)

/** Encodes dates as epoch days, timestamps as epoch milliseconds, and enums by name. */
fun Debt.toEntity() = DebtEntity(id, name, counterparty, direction.name, kind.name, principalMinor, totalPayableMinor,
    paidBeforeMinor, installmentMinor, installmentCount, repeat?.name, firstDueOn?.toEpochDays(), disbursementTransactionId,
    note, paidOffAt?.toEpochMilliseconds(), remindedFor?.toEpochDays(), createdAt.toEpochMilliseconds(), feeMinor, feeUpfront, cardAccountId)

fun DebtPaymentEntity.toDomain() = DebtPayment(id, debtId, transactionId, Instant.fromEpochMilliseconds(linkedAtMillis), creditedMinor)
