package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType

data class YearWin(val title: String, val detail: String, val amountMinor: Long? = null)
data class YearSuggestion(val title: String, val detail: String)
data class YearProgress(val wins: List<YearWin>, val suggestions: List<YearSuggestion>)

/** Uses recorded activity, never infers saving or historical debt balances from missing entries. */
fun yearProgress(
    rows: List<Transaction>, insights: YearInsights, today: LocalDate, zone: TimeZone,
    monthlyCap: Long?, debts: List<DebtStatus>,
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
    val wins = buildList {
        if (debtPaid > 0) add(YearWin("Little by little, paid.",
            "Confirmed payments linked to debts you owe." + if (previousPaid > 0)
                " ${money(previousPaid)} in the ${if (insights.toDate) "same period of" else "year"} ${year - 1}. Payments, not a balance comparison." else " Every payment deserves a little credit.", debtPaid))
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
    return YearProgress(wins, suggestions)
}
