package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Bill
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.PayPeriod
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.StatementStatus
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.WeekendRule
import ph.notifly.domain.model.billingDate
import ph.notifly.domain.model.debtPaymentsDue
import ph.notifly.domain.model.periodOn
import ph.notifly.domain.model.unbilledByCard
import ph.notifly.domain.model.upcoming

/** One captured ping on the home-screen widget. Drafts still waiting for an account are pending too. */
data class WidgetCapture(
    val title: String, val sourceApp: String?, val amountMinor: Long, val type: TransactionType,
    val confirmed: Boolean, val at: Instant, val route: String,
)

/** Today's notification captures and drafts, newest first. */
fun capturesOn(rows: List<Transaction>, drafts: List<CapturedDraft>, today: LocalDate, zone: TimeZone): List<WidgetCapture> {
    fun Instant.isToday() = toLocalDateTime(zone).date == today
    val captured = rows.filter { it.captureId != null && it.occurredAt.isToday() }.map {
        WidgetCapture(it.title, it.sourceApp, it.amountMinor, it.type, it.status == TransactionStatus.CONFIRMED, it.occurredAt, "edit/${it.id}")
    }
    val drafted = drafts.filter { it.occurredAt.isToday() }.map {
        WidgetCapture(it.title, it.sourceApp, it.amountMinor, it.type, confirmed = false, it.occurredAt, "draft/${it.id}")
    }
    return (captured + drafted).sortedByDescending { it.at }
}

const val DUE_WINDOW_DAYS = 5

/** [owed] marks a card balance estimate: what the card holds now, not a statement amount, and never overdue. A statement's amount still due is not [owed]. */
data class WidgetDue(val name: String, val dueOn: LocalDate, val amountMinor: Long, val route: String, val owed: Boolean = false)

/** The card's next due day on or after [today], clamped to short months. */
fun nextCardDue(dueDay: Int, today: LocalDate): LocalDate {
    val thisMonth = billingDate(today.year, today.month.number, dueDay)
    if (thisMonth >= today) return thisMonth
    val next = today.plus(1, DateTimeUnit.MONTH)
    return billingDate(next.year, next.month.number, dueDay)
}

/**
 * Overdue bills and installments plus everything due through [today] + [days], soonest first.
 * A card with a current statement in [statements] joins with its amount still due on the statement's due date,
 * so a missed date shows as overdue like a bill; it drops off once paid and never falls back to the estimate,
 * which would overstate what the bank asked for. Other cards with a due day and an owed balance join, less
 * installments not billed to them yet. A bill's pay-from account says nothing about whether it pays the card.
 */
fun duesWithin(bills: List<Bill>, debts: List<DebtStatus>, balances: List<AccountBalance>, today: LocalDate,
    days: Int = DUE_WINDOW_DAYS, statements: Map<Long, StatementStatus> = emptyMap()): List<WidgetDue> {
    val end = today.plus(days, DateTimeUnit.DAY)
    val confirmedBills = bills.filter { it.status == TransactionStatus.CONFIRMED }
    val billDues = upcoming(confirmedBills, today).all.map { WidgetDue(it.bill.name, it.dueOn, it.bill.amountMinor, "bills") }
    val debtDues = debtPaymentsDue(debts).map { (status, due) -> WidgetDue(status.debt.name, due.dueOn, due.amountMinor, "debt/${status.debt.id}") }
    val unbilled = unbilledByCard(debts.map { it.copy(today = today) })
    val cards = balances.filter { it.account.type == AccountType.CARD && !it.account.archived }
    val statementDues = cards.mapNotNull { b -> statements[b.account.id]?.takeIf { it.stillDueMinor > 0 }
        ?.let { WidgetDue(b.account.name, it.statement.dueOn, it.stillDueMinor, "account/${b.account.id}") } }
    val cardDues = statementDues + cards.filter { it.account.id !in statements }
        .map { it to it.estimate - (unbilled[it.account.id] ?: 0L) }.filter { it.second > 0 }
        .mapNotNull { (b, owed) -> b.account.dueDate?.let { WidgetDue(b.account.name, nextCardDue(it, today), owed, "account/${b.account.id}", owed = true) } }
    return (billDues + debtDues + cardDues).filter { it.dueOn <= end }
        .sortedWith(compareBy({ it.dueOn }, { it.name.lowercase() }))
}

enum class BudgetCadence { WEEKLY, FORTNIGHTLY, MONTHLY, PAY_SCHEDULE }

/** Reuses pay-period math: a budget resets the way a payday recurs. [anchor] is the first day of any period. */
fun budgetSchedule(cadence: BudgetCadence, anchor: LocalDate, paySchedule: PaySchedule?): PaySchedule = when (cadence) {
    BudgetCadence.WEEKLY -> PaySchedule.EveryWeeks(anchor, 1, WeekendRule.AS_SCHEDULED)
    BudgetCadence.FORTNIGHTLY -> PaySchedule.EveryWeeks(anchor, 2, WeekendRule.AS_SCHEDULED)
    BudgetCadence.MONTHLY -> PaySchedule.MonthDays(listOf(anchor.day), WeekendRule.AS_SCHEDULED)
    BudgetCadence.PAY_SCHEDULE -> paySchedule ?: PaySchedule.MonthDays(listOf(1), WeekendRule.AS_SCHEDULED)
}

data class BudgetLeft(val period: PayPeriod, val limitMinor: Long, val spentMinor: Long, val pendingMinor: Long, val today: LocalDate) {
    val leftMinor get() = limitMinor - spentMinor
    /** Today included. */
    val daysLeft get() = (period.next.toEpochDays() - today.toEpochDays()).toInt()
    val perDayMinor get() = leftMinor.coerceAtLeast(0L) / daysLeft
}

/**
 * Confirmed spending in the period [schedule] puts [today] in, counted the way Insights counts it:
 * transfer fees yes, transfer principal no. NEEDS_REVIEW expenses and expense drafts are reported apart and never subtracted.
 */
fun budgetLeft(rows: List<Transaction>, drafts: List<CapturedDraft>, schedule: PaySchedule, limitMinor: Long, today: LocalDate,
    zone: TimeZone): BudgetLeft {
    val period = schedule.periodOn(today)
    fun LocalDate.inPeriod() = this >= period.start && this < period.next
    val spent = rows.confirmedByDate(zone).filter { (day, row) -> row.type == TransactionType.EXPENSE && day.inPeriod() }
        .sumOf { it.second.amountMinor }
    val pending = rows.filter { it.status == TransactionStatus.NEEDS_REVIEW && it.type == TransactionType.EXPENSE &&
        it.occurredAt.toLocalDateTime(zone).date.inPeriod() }.sumOf { it.amountMinor } +
        drafts.filter { it.type == TransactionType.EXPENSE && it.occurredAt.toLocalDateTime(zone).date.inPeriod() }.sumOf { it.amountMinor }
    return BudgetLeft(period, limitMinor, spent, pending, today)
}

/** A monthly cap scaled to [period]'s length; a calendar-month budget keeps the cap as is. */
fun proratedLimit(monthlyCapMinor: Long, period: PayPeriod, cadence: BudgetCadence): Long =
    if (cadence == BudgetCadence.MONTHLY) monthlyCapMinor
    else monthlyCapMinor * (period.next.toEpochDays() - period.start.toEpochDays()) * 12 / 365

/** "Overdue · 2 days", "Due today", "Due tomorrow" or "In 3 days". Words, so overdue never rests on color. */
fun dueLabel(dueOn: LocalDate, today: LocalDate): String = when (val days = (dueOn.toEpochDays() - today.toEpochDays()).toInt()) {
    0 -> "Due today"
    1 -> "Due tomorrow"
    -1 -> "Overdue · 1 day"
    else -> if (days < 0) "Overdue · ${-days} days" else "In $days days"
}

/** "Biweekly · Oct 5 – Oct 18": the period's first and last day. */
fun periodLabel(cadence: BudgetCadence, period: PayPeriod): String {
    val name = when (cadence) {
        BudgetCadence.WEEKLY -> "This week"
        BudgetCadence.FORTNIGHTLY -> "Biweekly"
        BudgetCadence.MONTHLY -> "This month"
        BudgetCadence.PAY_SCHEDULE -> "This pay period"
    }
    return "$name · ${shortDate(period.start)} – ${shortDate(period.next.minus(1, DateTimeUnit.DAY))}"
}
