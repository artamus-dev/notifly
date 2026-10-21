package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

const val DEBT_PAYMENTS_CATEGORY = "Debt payments"

/** Category given to the money that started a debt; Insights also leaves those rows out by link. */
const val LOAN_CATEGORY = "Loan"

enum class DebtDirection { I_OWE, OWED_TO_ME }

/** INSTALLMENT has a fixed schedule; OPEN is a balance paid down whenever. */
enum class DebtKind { INSTALLMENT, OPEN }

/** Payments to a debt you owe are expenses; repayments to you are income. */
val DebtDirection.paymentType get() = if (this == DebtDirection.I_OWE) TransactionType.EXPENSE else TransactionType.INCOME

/** The money that started the debt moves the other way: a loan arrives as income, a loan you give leaves as an expense. */
val DebtDirection.disbursementType get() = if (this == DebtDirection.I_OWE) TransactionType.INCOME else TransactionType.EXPENSE

/**
 * Money owed between the user and a lender or person. A debt is never a [Transaction]: only the
 * linked payment transactions move money, and only confirmed ones reduce what is left. The user enters
 * what they will pay in total, the way lenders quote it; interest is whatever that total holds beyond
 * the principal and any fee rolled into it. Debts never sync.
 */
data class Debt(
    val id: Long = 0,
    val name: String,
    val counterparty: String = "",
    val direction: DebtDirection,
    val kind: DebtKind,
    val principalMinor: Long,              // the amount borrowed or lent, in centavos
    val totalPayableMinor: Long,           // what will be paid in total; the gap to principal is interest and fees
    val paidBeforeMinor: Long = 0,         // paid before tracking started, so old payments need no backfill
    val installmentMinor: Long? = null,
    val installmentCount: Int? = null,
    val repeat: BillRepeat? = null,        // WEEKLY or MONTHLY for installments
    val firstDueOn: LocalDate? = null,
    val disbursementTransactionId: Long? = null,
    val note: String = "",
    val feeMinor: Long = 0,                // a one-off fee for taking the debt; part of its cost either way
    val feeUpfront: Boolean = false,       // paid at the start, so it is not in totalPayableMinor
    val paidOffAt: Instant? = null,        // set when the user closes a debt early, e.g. a waived balance
    val remindedFor: LocalDate? = null,
    val createdAt: Instant,
) {
    val interestMinor get() = (totalPayableMinor - principalMinor - if (feeUpfront) 0 else feeMinor).coerceAtLeast(0)

    /** A fee inside the total can't exceed the extra the total holds; an upfront fee is paid outside it. */
    val feeFitsTotal get() = feeFitsTotal(feeMinor, feeUpfront, principalMinor, totalPayableMinor)

    /** Interest plus fee: what borrowing costs beyond the principal. */
    val extraCostMinor get() = interestMinor + feeMinor

    /** The extra cost spread over the payments, rounded up so a savings target never falls short. */
    val extraCostPerPaymentMinor: Long? get() = installmentCount?.takeIf { it > 0 }?.let { (extraCostMinor + it - 1) / it }

    /** Always computed from the anchor, so Jan 31 gives Feb 28 and then Mar 31 with no drift. */
    fun dueOn(n: Int): LocalDate {
        val first = requireNotNull(firstDueOn)
        return if (repeat == BillRepeat.WEEKLY) first.plus(n, DateTimeUnit.WEEK) else first.plus(n, DateTimeUnit.MONTH)
    }

    /**
     * Checks user-entered fields without modifying the debt.
     *
     * @throws IllegalArgumentException with a message for the user when a field is invalid.
     */
    fun validate() {
        require(name.isNotBlank()) { "Enter a name." }
        require(principalMinor > 0) { "Enter an amount above zero." }
        require(totalPayableMinor >= principalMinor) { "Total payable can't be less than the amount." }
        require(feeMinor >= 0) { "Fee can't be negative." }
        require(feeFitsTotal) { "Fee can't be more than the extra in the total." }
        require(paidBeforeMinor in 0..totalPayableMinor) { "Already paid can't be more than the total." }
        if (kind == DebtKind.INSTALLMENT) {
            val each = installmentMinor
            val count = installmentCount
            require(each != null && each > 0) { "Enter a payment above zero." }
            require(count != null && count in 1..600) { "Enter 1 to 600 payments." }
            require(repeat == BillRepeat.WEEKLY || repeat == BillRepeat.MONTHLY) { "Choose weekly or monthly." }
            require(firstDueOn != null) { "Choose the first due date." }
        }
    }
}

/**
 * Links one transaction to one debt. The transaction's own status decides whether it counts yet.
 * [creditedMinor] is the part agreed to count toward the debt, e.g. 5,000 of a 6,000 dinner; null counts all of it.
 */
data class DebtPayment(val id: Long = 0, val debtId: Long, val transactionId: Long, val linkedAt: Instant, val creditedMinor: Long? = null)

data class InstallmentDue(val index: Int, val dueOn: LocalDate, val amountMinor: Long)

/**
 * A debt with its linked payments resolved. Confirmed payments reduce [remainingMinor]; payments
 * still in review only show as [pendingMinor], the same rule the headline balance follows.
 */
data class DebtStatus(val debt: Debt, val payments: List<Transaction>, val credits: Map<Long, Long> = emptyMap()) {
    /** What [payment] counts toward the debt. Capped at its amount, since editing the transaction leaves the credit as it was. */
    fun counted(payment: Transaction) = minOf(credits[payment.id] ?: payment.amountMinor, payment.amountMinor)
    val confirmedMinor = payments.filter { it.status == TransactionStatus.CONFIRMED }.sumOf(::counted)
    val pendingMinor = payments.filter { it.status == TransactionStatus.NEEDS_REVIEW }.sumOf(::counted)
    val paidMinor = debt.paidBeforeMinor + confirmedMinor
    val remainingMinor = debt.totalPayableMinor - paidMinor
    val overpaidMinor = (-remainingMinor).coerceAtLeast(0)
    val paidOff = debt.paidOffAt != null || remainingMinor <= 0
    val percentPaid = if (debt.totalPayableMinor <= 0) 100 else (paidMinor.coerceIn(0, debt.totalPayableMinor) * 100 / debt.totalPayableMinor).toInt()

    /** Progress counts money, not payment count, so partial and catch-up payments both land correctly. */
    fun installmentCovered(n: Int): Boolean {
        val each = debt.installmentMinor ?: return false
        return paidMinor >= if (n == (debt.installmentCount ?: 0) - 1) debt.totalPayableMinor else minOf(each * (n + 1), debt.totalPayableMinor)
    }

    val nextDue: InstallmentDue? get() {
        val each = debt.installmentMinor
        val count = debt.installmentCount
        if (paidOff || debt.kind != DebtKind.INSTALLMENT || each == null || count == null || debt.firstDueOn == null) return null
        val n = (paidMinor / each).toInt().coerceAtMost(count - 1)
        val owedByThen = if (n == count - 1) debt.totalPayableMinor else minOf(each * (n + 1), debt.totalPayableMinor)
        return InstallmentDue(n, debt.dueOn(n), (owedByThen - paidMinor).coerceAtLeast(0))
    }

    fun overdueDays(today: LocalDate): Int = nextDue?.let { (today.toEpochDays() - it.dueOn.toEpochDays()).toInt() }?.coerceAtLeast(0) ?: 0

    fun needsAttention(today: LocalDate) = nextDue?.let { it.dueOn <= today } ?: false
}

/** Joins debts to their linked transactions; links whose transaction is missing are ignored. */
fun debtStatuses(debts: List<Debt>, links: List<DebtPayment>, transactions: List<Transaction>): List<DebtStatus> {
    val byId = transactions.associateBy { it.id }
    val byDebt = links.groupBy { it.debtId }
    return debts.map { debt ->
        val links = byDebt[debt.id].orEmpty()
        DebtStatus(debt, links.mapNotNull { byId[it.transactionId] }.sortedByDescending { it.occurredAt },
            links.mapNotNull { link -> link.creditedMinor?.let { link.transactionId to it } }.toMap())
    }
}

fun feeFitsTotal(feeMinor: Long, upfront: Boolean, principalMinor: Long, totalPayableMinor: Long) =
    upfront || feeMinor <= totalPayableMinor - principalMinor

/** Payments still to make on debts you owe, soonest first: what the Bills tab lists beside bills. */
fun debtPaymentsDue(statuses: List<DebtStatus>): List<Pair<DebtStatus, InstallmentDue>> =
    statuses.filter { it.debt.direction == DebtDirection.I_OWE }
        .mapNotNull { s -> s.nextDue?.let { s to it } }
        .sortedWith(compareBy({ it.second.dueOn }, { it.first.debt.name.lowercase() }))

/** Installments due today or earlier: what the Debts tab badges. */
fun debtsNeedingAttention(statuses: List<DebtStatus>, today: LocalDate): Int = statuses.count { it.needsAttention(today) }

/** Transactions already tied to any debt, as a payment or as the money that started one. */
fun linkedToDebts(debts: List<Debt>, links: List<DebtPayment>): Set<Long> =
    links.mapTo(mutableSetOf()) { it.transactionId } + debts.mapNotNull { it.disbursementTransactionId }

/** All unlinked transactions of [type], ranked by amount, title match, then recency. */
fun debtLinkHistory(type: TransactionType, amountMinor: Long?, name: String, transactions: List<Transaction>,
    linked: Set<Long>): List<Transaction> {
    val words = name.trim()
    return transactions.asSequence()
        .filter { it.type == type && it.id !in linked }
        .sortedWith(compareBy<Transaction>({ it.amountMinor != amountMinor },
            { words.isEmpty() || !it.title.contains(words, ignoreCase = true) }).thenByDescending { it.occurredAt })
        .toList()
}

/** Transactions of [type] not tied to any debt and dated within [days] before [today], inclusive in [zone]. */
fun debtLinkCandidates(type: TransactionType, amountMinor: Long?, name: String, transactions: List<Transaction>,
    linked: Set<Long>, today: LocalDate, zone: TimeZone = TimeZone.currentSystemDefault(), days: Int = 60): List<Transaction> {
    val from = today.minus(days, DateTimeUnit.DAY)
    return debtLinkHistory(type, amountMinor, name,
        transactions.filter { it.occurredAt.toLocalDateTime(zone).date >= from }, linked)
}

/** True when [transaction] is a strong suggestion for the debt: same amount or the name in its title. */
fun isDebtSuggestion(transaction: Transaction, amountMinor: Long?, name: String) =
    transaction.amountMinor == amountMinor || (name.isNotBlank() && transaction.title.contains(name.trim(), ignoreCase = true))
