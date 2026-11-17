package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Bill
import ph.notifly.domain.model.BillDuePayment
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.CardDuePayment
import ph.notifly.domain.model.CardOwed
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.InstallmentDuePayment
import ph.notifly.domain.model.PayPeriod
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.StatementStatus
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.WeekendRule
import ph.notifly.domain.model.duePayments
import ph.notifly.domain.model.periodOn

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

/**
 * Overdue bills, installments and past-due card statements plus everything due through [today] + [days], soonest first.
 * A thin filter over [duePayments], so Home, the widget and the Bills tab agree. A bill replaced by a debt is gone;
 * a bill charged to a card stays listed (the widget lists, it does not total). A card with a current statement in
 * [statements] shows its amount still due and drops off once paid; other cards with a due day and an owed balance
 * show the estimate, less installments not billed to them yet.
 */
fun duesWithin(bills: List<Bill>, debts: List<DebtStatus>, balances: List<AccountBalance>, today: LocalDate,
    days: Int = DUE_WINDOW_DAYS, statements: Map<Long, StatementStatus> = emptyMap()): List<WidgetDue> {
    val end = today.plus(days, DateTimeUnit.DAY)
    val cards = balances.filter { it.account.type == AccountType.CARD }.map { CardOwed(it.account, it.estimate) }
    return duePayments(bills, debts, cards, statements.values, today).filter { it.dueOn <= end }.map {
        when (it) {
            is BillDuePayment -> WidgetDue(it.name, it.dueOn, it.amountMinor, "bills")
            is InstallmentDuePayment -> WidgetDue(it.name, it.dueOn, it.amountMinor, "debt/${it.status.debt.id}")
            is CardDuePayment -> WidgetDue(it.name, it.dueOn, it.amountMinor, "account/${it.account.id}", owed = it.owed)
        }
    }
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
