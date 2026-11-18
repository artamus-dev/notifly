package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.Goal
import ph.notifly.domain.model.GoalEntry
import ph.notifly.domain.model.GoalEntryKind
import ph.notifly.domain.model.PurchaseRefund
import ph.notifly.domain.model.PurchaseShare
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType

data class YearWin(val title: String, val detail: String, val amountMinor: Long? = null)
data class YearSuggestion(val title: String, val detail: String)
data class YearGoalLine(val id: Long, val name: String, val setAsideMinor: Long, val targetMinor: Long)
data class YearGoals(val netSetAsideMinor: Long, val reached: List<YearGoalLine>, val active: List<YearGoalLine>)
/** [paidMinor] is 0 when the debt was closed early with a balance left. */
data class YearPaidOff(val id: Long, val name: String, val paidMinor: Long, val direction: DebtDirection, val on: LocalDate)
data class YearProgress(val wins: List<YearWin>, val suggestions: List<YearSuggestion>,
    val goals: YearGoals? = null, val paidOff: List<YearPaidOff> = emptyList())

/** Null when nothing was set aside or taken out in [year]. A goal counts as reached in [year] when its running total first meets the target on a date in [year]. */
fun yearGoals(year: Int, goals: List<Goal>, entries: List<GoalEntry>): YearGoals? {
    val inYear = entries.filter { it.on.year == year }
    if (inYear.isEmpty()) return null
    val yearEnd = LocalDate(year, 12, 31)
    fun signed(entry: GoalEntry) = if (entry.kind == GoalEntryKind.SET_ASIDE) entry.amountMinor else -entry.amountMinor
    val reached = mutableListOf<Pair<LocalDate, YearGoalLine>>()
    val active = mutableListOf<YearGoalLine>()
    for (goal in goals) {
        val sorted = entries.filter { it.goalId == goal.id && it.on <= yearEnd }.sortedWith(compareBy({ it.on }, { it.id }))
        if (sorted.isEmpty()) continue
        var running = 0L
        var reachedOn: LocalDate? = null
        for (entry in sorted) {
            running += signed(entry)
            if (reachedOn == null && running >= goal.targetMinor) reachedOn = entry.on
        }
        val line = YearGoalLine(goal.id, goal.name, running.coerceAtLeast(0), goal.targetMinor)
        if (reachedOn != null && reachedOn.year == year) reached += reachedOn to line
        else if (goal.archivedAt == null && running < goal.targetMinor) active += line
    }
    val byFraction = Comparator<YearGoalLine> { x, y -> (y.setAsideMinor * x.targetMinor).compareTo(x.setAsideMinor * y.targetMinor) }
    return YearGoals(
        netSetAsideMinor = inYear.sumOf { signed(it) },
        reached = reached.sortedBy { it.first }.map { it.second },
        active = active.sortedWith(byFraction),
    )
}

/** The day [status] became paid off: its manual close date, else the confirmed payment that cleared it; null when only the opening "already paid" amount covers it. */
fun debtPaidOffOn(status: DebtStatus, zone: TimeZone, shares: List<PurchaseShare> = emptyList(),
                  refunds: List<PurchaseRefund> = emptyList(), rows: List<Transaction> = emptyList()): LocalDate? {
    if (!status.paidOff) return null
    val debt = status.debt
    debt.paidOffAt?.let { return it.toLocalDateTime(zone).date }
    var paid = debt.paidBeforeMinor
    if (paid >= debt.totalPayableMinor) return null
    val purchaseId = shares.firstOrNull { it.debtId == debt.id }?.purchaseId
    val byId = rows.associateBy { it.id }
    val credits = refunds.filter { it.purchaseId == purchaseId }.mapNotNull { refund ->
        byId[refund.refundTransactionId]?.takeIf { it.status == TransactionStatus.CONFIRMED }?.let { it.occurredAt to refund.friendMinor }
    }
    val payments = status.payments.filter { it.status == TransactionStatus.CONFIRMED }.map { payment ->
        payment.occurredAt to if (status.sharedPurchase && payment.type == TransactionType.EXPENSE) -status.counted(payment) else status.counted(payment)
    }
    for ((at, amount) in (payments + credits).sortedBy { it.first }) {
        if (amount > 0 && paid >= debt.totalPayableMinor - amount) return at.toLocalDateTime(zone).date
        paid += amount
    }
    return null
}

fun yearPaidOff(year: Int, statuses: List<DebtStatus>, zone: TimeZone, shares: List<PurchaseShare> = emptyList(),
                refunds: List<PurchaseRefund> = emptyList(), rows: List<Transaction> = emptyList()): List<YearPaidOff> =
    statuses.mapNotNull { status ->
        debtPaidOffOn(status, zone, shares, refunds, rows)?.takeIf { it.year == year }?.let { on ->
            YearPaidOff(status.debt.id, status.debt.name, if (status.remainingMinor <= 0) status.paidMinor else 0, status.debt.direction, on)
        }
    }.sortedBy { it.on }

/** Uses recorded activity, never infers saving or historical debt balances from missing entries. */
fun yearProgress(
    rows: List<Transaction>, insights: YearInsights, today: LocalDate, zone: TimeZone,
    monthlyCap: Long?, debts: List<DebtStatus>, goals: List<Goal> = emptyList(), goalEntries: List<GoalEntry> = emptyList(),
    shares: List<PurchaseShare> = emptyList(), refunds: List<PurchaseRefund> = emptyList(), grossRows: List<Transaction> = rows,
): YearProgress {
    val year = insights.year
    val end = if (insights.toDate) today else LocalDate(year, 12, 31)
    val previousEnd = end.minus(1, DateTimeUnit.YEAR)
    val confirmed = rows.filter { it.status == TransactionStatus.CONFIRMED }
    fun recordedMonths(inYear: Int) = confirmed.filter {
        val date = it.occurredAt.toLocalDateTime(zone).date
        date.year == inYear && (inYear < today.year || inYear == today.year && date.month.ordinal < today.month.ordinal) &&
            date.month.ordinal < (if (insights.toDate) today.month.ordinal else 12)
    }.map { it.occurredAt.toLocalDateTime(zone).month.ordinal }.toSet()
    val months = recordedMonths(year)
    val previous = yearInsights(rows, year - 1, today, zone)
    val comparableMonths = months intersect recordedMonths(year - 1)
    // shortcut: comparisons reuse today's cap, use monthly snapshots when budget history exists.
    val cap = monthlyCap?.takeIf { it > 0 }
    fun underBudget(month: Int, data: YearInsights) = (data.monthlySpend[month] ?: 0) <= requireNotNull(cap)
    val owed = debts.filter { it.debt.direction == DebtDirection.I_OWE }
    fun paid(inYear: Int, until: LocalDate) = owed.sumOf { status ->
        status.payments.filter {
            val date = it.occurredAt.toLocalDateTime(zone).date
            it.status == TransactionStatus.CONFIRMED && it.type == TransactionType.EXPENSE && date.year == inYear && date <= until
        }.distinctBy { it.id }.sumOf(status::counted)
    }
    val debtPaid = paid(year, end)
    val previousPaid = paid(year - 1, previousEnd)
    val goalSummary = yearGoals(year, goals, goalEntries)
    val paidOff = yearPaidOff(year, debts, zone, shares, refunds, grossRows)
    val wins = buildList {
        if (debtPaid > 0) add(YearWin("Little by little, paid.",
            "Confirmed payments linked to debts you owe." + if (previousPaid > 0)
                " ${money(previousPaid)} in the ${if (insights.toDate) "same period of" else "year"} ${year - 1}. Payments, not a balance comparison." else " Every payment deserves a little credit.", debtPaid))
        paidOff.filter { it.direction == DebtDirection.I_OWE }.forEach {
            add(YearWin("Paid off.", "${it.name} is paid off. Nothing left to pay.", it.paidMinor.takeIf { m -> m > 0 }))
        }
        goalSummary?.reached?.forEach {
            add(YearWin("Goal reached.", "You set aside ${money(it.targetMinor)} for ${it.name}.", it.targetMinor))
        }
        if (cap != null && months.any { underBudget(it, insights) }) {
            val count = months.count { underBudget(it, insights) }
            val improvement = comparableMonths.count { underBudget(it, insights) } - comparableMonths.count { underBudget(it, previous) }
            add(YearWin("Room to breathe.", "$count of ${months.size} completed months with records were within your current ${money(cap)} monthly limit." +
                if (improvement > 0) " That's $improvement more than ${year - 1} across ${comparableMonths.size} matching months, using today's limit for both." else " Small wins still count."))
        }
        if (insights.flow.net > 0) add(YearWin("A little room for tomorrow.",
            "Recorded income exceeded spending. If this money is still available, give a little of it a savings job.", insights.flow.net))
        if (insights.confirmed > 0) add(YearWin("You showed up for your money.",
            "${insights.confirmed} confirmed ${if (insights.confirmed == 1) "transaction" else "transactions"}. A clearer picture starts with one check."))
    }
    val suggestions = buildList {
        if (insights.confirmed == 0) {
            add(YearSuggestion("Start with one check.", "Review a captured transaction or add one manually. Your next review grows from what you confirm."))
        } else {
            if (cap == null) add(YearSuggestion("Give next month a little shape.", "In Settings → Budgets, choose a monthly limit that leaves room for essentials. Adjust it as you learn."))
            else add(YearSuggestion("A five-minute money date.", "Check Budgets once a week. If a limit keeps getting squeezed, adjust the plan before cutting essentials."))
            if (debtPaid > 0) add(YearSuggestion("Keep the next payment in sight.", "Check the next due date in Debts and make room for it in your budget before optional purchases."))
            else if (insights.flow.net > 0) add(YearSuggestion("Give spare money a job.", "After essentials and upcoming bills, choose a small amount you can comfortably set aside. Small and repeatable is enough."))
            else add(YearSuggestion("Make room, gently.", "Start with one optional expense you could trim. A tight year is information, not a verdict."))
            add(YearSuggestion("Let the cart sleep on it.", "For your next non-essential purchase, try a 24-hour pause. Still want it, and it fits the plan? Decide then."))
        }
    }
    return YearProgress(wins, suggestions, goals = goalSummary, paidOff = paidOff)
}
