package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.plus

/** A card account with what it owes now (positive = debt); callers pass the ledger's balance estimate. Include archived cards. */
data class CardOwed(val account: Account, val owedMinor: Long)

/** Something to pay by a date. Counted once where money leaves: a bill charged to a card is listed but never totaled. */
sealed interface DuePayment {
    val name: String
    val dueOn: LocalDate
    val amountMinor: Long
    val counted: Boolean
}

data class BillDuePayment(val bill: Bill, override val dueOn: LocalDate, val chargedToCard: Boolean) : DuePayment {
    override val name get() = bill.name
    override val amountMinor get() = bill.amountMinor
    override val counted get() = !chargedToCard
}

data class InstallmentDuePayment(val status: DebtStatus, val due: InstallmentDue) : DuePayment {
    override val name get() = status.debt.name
    override val dueOn get() = due.dueOn
    override val amountMinor get() = due.amountMinor
    override val counted get() = true
}

/** [statement] null means the amount is the card's owed estimate, not what the bank asked for. */
data class CardDuePayment(val account: Account, override val dueOn: LocalDate, override val amountMinor: Long,
    val statement: StatementStatus?) : DuePayment {
    val owed get() = statement == null
    override val name get() = account.name
    override val counted get() = true
}

fun nextCardDue(dueDay: Int, today: LocalDate): LocalDate {
    val thisMonth = billingDate(today.year, today.month.number, dueDay)
    if (thisMonth >= today) return thisMonth
    val next = today.plus(1, DateTimeUnit.MONTH)
    return billingDate(next.year, next.month.number, dueDay)
}

fun DuePayment.overdue(today: LocalDate): Boolean = when (this) {
    is CardDuePayment -> statement?.overdue(today) ?: false
    else -> dueOn < today
}

private val dueOrder = compareBy<DuePayment>({ it.dueOn }, { it.name.lowercase() })

/** Next unpaid due payment per bill, debt and card, soonest first (dueOn, then name lowercase). */
fun duePayments(bills: List<Bill>, debts: List<DebtStatus>, cards: List<CardOwed>, statements: Collection<StatementStatus>,
    today: LocalDate): List<DuePayment> {
    val cardIds = cards.mapTo(mutableSetOf()) { it.account.id }
    val billDues = bills.filter { it.status == TransactionStatus.CONFIRMED && it.replacedByDebtId == null }
        .mapNotNull { bill -> bill.nextDue?.let { BillDuePayment(bill, it, bill.accountId in cardIds) } }
    val installments = debtPaymentsDue(debts).map { (status, due) -> InstallmentDuePayment(status, due) }
    val current = statements.filter { it.current }.associateBy { it.statement.cardAccountId }
    val unbilled = unbilledByCard(debts.map { it.copy(today = today) })
    val cardDues = cards.filter { !it.account.archived }.mapNotNull { (account, owedMinor) ->
        val statement = current[account.id]
        if (statement != null) {
            statement.takeIf { it.stillDueMinor > 0 }
                ?.let { CardDuePayment(account, it.statement.dueOn, it.stillDueMinor, it) }
        } else {
            val owed = owedMinor - (unbilled[account.id] ?: 0L)
            account.dueDate?.takeIf { owed > 0 }?.let { CardDuePayment(account, nextCardDue(it, today), owed, null) }
        }
    }
    return (billDues + installments + cardDues).sortedWith(dueOrder)
}

data class DueGroups(val overdue: List<DuePayment>, val thisWeek: List<DuePayment>, val later: List<DuePayment>) {
    val all get() = overdue + thisWeek + later
}

/** This week is today through today + 6. Input order is kept within each group. */
fun List<DuePayment>.grouped(today: LocalDate): DueGroups {
    val weekEnd = today.plus(6, DateTimeUnit.DAY)
    val (late, rest) = partition { it.overdue(today) }
    val (week, later) = rest.partition { it.dueOn <= weekEnd }
    return DueGroups(late, week, later)
}

data class DueSummary(val dueSoonMinor: Long, val dueSoonCount: Int, val next: DuePayment?, val overdueMinor: Long, val overdueCount: Int)

/** Counted entries only: next 30 days inclusive, overdue apart. One entry per item, no recurrence projection. */
fun List<DuePayment>.summary(today: LocalDate): DueSummary {
    val counted = filter { it.counted }
    val late = counted.filter { it.overdue(today) }
    val end = today.plus(30, DateTimeUnit.DAY)
    val soon = counted.filter { !it.overdue(today) && it.dueOn <= end }
    return DueSummary(soon.sumOf { it.amountMinor }, soon.size, soon.firstOrNull(), late.sumOf { it.amountMinor }, late.size)
}

/**
 * What the Bills tab badges: overdue bills (charged-to-card ones included) and card statements, plus detected bills
 * and [statementDrafts] awaiting review. Overdue installments badge the Debts tab instead, so one late payment never badges two tabs.
 */
fun dueNeedingAttention(payments: List<DuePayment>, bills: List<Bill>, today: LocalDate, statementDrafts: Int = 0): Int =
    statementDrafts + payments.count { it !is InstallmentDuePayment && it.overdue(today) } +
        bills.count { it.status == TransactionStatus.NEEDS_REVIEW && it.replacedByDebtId == null }

/** One calendar entry. [paid]: settled. [carried]: an older card statement whose unpaid part moved into the next statement; never due, never paid. */
data class CalendarDue(val payment: DuePayment, val paid: Boolean, val carried: Boolean = false, val billOccurrence: BillOccurrence? = null)

fun dueCalendar(bills: List<Bill>, payments: List<BillPayment>, debts: List<DebtStatus>, cards: List<CardOwed>,
    statements: Collection<StatementStatus>, today: LocalDate, from: LocalDate, to: LocalDate): List<CalendarDue> {
    val cardIds = cards.mapTo(mutableSetOf()) { it.account.id }
    val billEntries = billOccurrences(bills.filter { it.replacedByDebtId == null }, payments, from, to).map {
        CalendarDue(BillDuePayment(it.bill, it.dueOn, it.bill.accountId in cardIds), paid = it.paid, billOccurrence = it)
    }
    val installmentEntries = debts.filter {
        it.debt.direction == DebtDirection.I_OWE && !it.debt.billedToCard && it.debt.kind == DebtKind.INSTALLMENT
    }.flatMap { status ->
        val debt = status.debt
        val each = debt.installmentMinor
        val count = debt.installmentCount
        if (each == null || count == null || debt.firstDueOn == null) return@flatMap emptyList()
        fun cum(k: Int) = if (k == count) debt.totalPayableMinor else minOf(each * k, debt.totalPayableMinor)
        (0 until count).filter { debt.dueOn(it) in from..to }.mapNotNull { n ->
            val covered = status.installmentCovered(n)
            if (status.paidOff && !covered) null
            else CalendarDue(InstallmentDuePayment(status, InstallmentDue(n, debt.dueOn(n), cum(n + 1) - cum(n))), paid = covered)
        }
    }
    val accounts = cards.associate { it.account.id to it.account }
    val statementEntries = statements.filter { it.statement.dueOn in from..to }.mapNotNull { s ->
        val account = accounts[s.statement.cardAccountId] ?: return@mapNotNull null
        val closing = s.statement.closingBalanceMinor
        when (s.outcome) {
            StatementOutcome.PAID -> CalendarDue(CardDuePayment(account, s.statement.dueOn, closing, s), paid = true)
            StatementOutcome.DUE -> CalendarDue(CardDuePayment(account, s.statement.dueOn, s.stillDueMinor, s), paid = false)
            StatementOutcome.PARTLY_PAID, StatementOutcome.UNPAID ->
                CalendarDue(CardDuePayment(account, s.statement.dueOn, closing, s), paid = false, carried = true)
        }
    }
    val owedEntries = duePayments(emptyList(), debts, cards, statements, today)
        .filterIsInstance<CardDuePayment>().filter { it.statement == null && it.dueOn in from..to }
        .map { CalendarDue(it, paid = false) }
    return (billEntries + installmentEntries + statementEntries + owedEntries)
        .sortedWith(compareBy({ it.payment.dueOn }, { it.payment.name.lowercase() }))
}

data class CalendarTotals(val dueMinor: Long, val paidMinor: Long)

fun List<CalendarDue>.totals(): CalendarTotals = CalendarTotals(
    dueMinor = filter { it.payment.counted && !it.paid && !it.carried }.sumOf { it.payment.amountMinor },
    paidMinor = filter { it.payment.counted && it.paid }.sumOf { it.payment.amountMinor },
)

/** Optional and never owed: shown apart from due payments, never totaled or overdue. */
data class PlannedSetAside(val goal: Goal, val on: LocalDate, val amountMinor: Long)

fun plannedSetAsides(statuses: List<GoalStatus>, today: LocalDate, from: LocalDate, to: LocalDate): List<PlannedSetAside> =
    statuses.flatMap { status ->
        val ask = status.askMinor
        val schedule = status.schedule
        if (ask == null || schedule == null || status.goal.archivedAt != null) emptyList()
        else schedule.goalDays(status.goal.cadence, maxOf(from, today, status.goal.startedOn), to)
            .map { PlannedSetAside(status.goal, it, ask) }
    }.sortedWith(compareBy({ it.on }, { it.goal.name.lowercase() }))

/** Every stored statement of every card with its payments, newest first per card. */
fun allStatementStatuses(accounts: List<Account>, statements: List<CardStatement>, rows: List<Transaction>,
    today: LocalDate, zone: TimeZone): List<StatementStatus> =
    accounts.filter { it.type == AccountType.CARD }.flatMap { statementStatuses(it, statements, rows, today, zone) }
