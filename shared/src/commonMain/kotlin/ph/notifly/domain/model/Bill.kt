package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * How a bill repeats. [LAST_WEEKDAY] repeats on the last weekday of [Bill.startsOn]'s kind (say, the last Friday)
 * each month; [STATEMENT] is due [Bill.daysAfterStatement] days after a monthly [Bill.statementDay].
 */
enum class BillRepeat { ONCE, WEEKLY, MONTHLY, YEARLY, BIWEEKLY, LAST_WEEKDAY, LAST_BUSINESS_DAY, STATEMENT }

/**
 * Something the user has to pay by a date. A due notice is not a money movement, so a bill is
 * never a [Transaction]; paying it links to one. Detected bills start NEEDS_REVIEW and stay out of
 * totals and the calendar until the user confirms them. Bills never sync.
 */
data class Bill(
    val id: Long = 0,
    val name: String,
    val amountMinor: Long,          // centavos. Never Double for money.
    val category: String = "Bills",
    val accountId: Long? = null,
    val startsOn: LocalDate,
    val repeat: BillRepeat,
    val settled: Int = 0,           // occurrences paid or skipped; nextDue = occurrence(settled)
    val status: TransactionStatus,  // NEEDS_REVIEW while a detected bill awaits the user
    val detected: Boolean = false,  // true when on-device capture proposed it
    val sourceApp: String? = null,
    val captureId: Long? = null,
    val remindedFor: LocalDate? = null,
    val createdAt: Instant,
    val replacedByDebtId: Long? = null, // set when the person replaced this hand-made or detected bill with a debt; the bill then stays hidden and only keeps detection from re-proposing it
    val statementDay: Int? = null,      // STATEMENT only: the biller's statement day of the month, 1..31
    val daysAfterStatement: Int = 0,    // STATEMENT only: days from the statement to the due date
    val windowDays: Int = 0,            // the billing window opens this many days before each due date; 0 means a fixed date
) {
    /**
     * Always computed from the anchor, so Jan 31 gives Feb 28 and then Mar 31 with no drift. Strictly increasing,
     * and never before [startsOn]: month-based rules start at their first date on or after it.
     */
    fun occurrence(n: Int): LocalDate = when (repeat) {
        BillRepeat.ONCE -> startsOn
        BillRepeat.WEEKLY -> startsOn.plus(n, DateTimeUnit.WEEK)
        BillRepeat.BIWEEKLY -> startsOn.plus(2L * n, DateTimeUnit.WEEK)
        BillRepeat.MONTHLY -> startsOn.plus(n, DateTimeUnit.MONTH)
        BillRepeat.YEARLY -> startsOn.plus(n, DateTimeUnit.YEAR)
        BillRepeat.LAST_WEEKDAY, BillRepeat.LAST_BUSINESS_DAY, BillRepeat.STATEMENT -> {
            // A statement up to three months earlier can still fall due on or after the start (Dec 31 + 60 days is Mar 1).
            val base = LocalDate(startsOn.year, startsOn.month, 1).minus(3, DateTimeUnit.MONTH)
            val first = (0..5).first { ruleIn(base.plus(it, DateTimeUnit.MONTH)) >= startsOn }
            ruleIn(base.plus(first + n, DateTimeUnit.MONTH))
        }
    }

    /** This rule's due date for the month starting [monthStart]. */
    private fun ruleIn(monthStart: LocalDate): LocalDate {
        val last = monthStart.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
        return when (repeat) {
            BillRepeat.LAST_WEEKDAY -> last.minus((last.dayOfWeek.isoDayNumber - startsOn.dayOfWeek.isoDayNumber + 7) % 7, DateTimeUnit.DAY)
            BillRepeat.LAST_BUSINESS_DAY -> last.minus(when (last.dayOfWeek) { DayOfWeek.SATURDAY -> 1; DayOfWeek.SUNDAY -> 2; else -> 0 }, DateTimeUnit.DAY)
            else -> billingDate(monthStart.year, monthStart.month.number, statementDay ?: startsOn.day).plus(daysAfterStatement, DateTimeUnit.DAY)
        }
    }

    /** The first day of the billing window that ends on [due]; [due] itself for a fixed-date bill. */
    fun windowStart(due: LocalDate): LocalDate = due.minus(windowDays, DateTimeUnit.DAY)

    /** [count] due dates from occurrence [from], for previewing a schedule before saving it. */
    fun preview(count: Int = 3, from: Int = 0): List<LocalDate> =
        if (repeat == BillRepeat.ONCE) listOf(startsOn) else List(count) { occurrence(from + it) }

    /** True when [other] has different due dates; amount, name, account and window changes keep the schedule. */
    fun scheduleDiffers(other: Bill) = startsOn != other.startsOn || repeat != other.repeat ||
        statementDay != other.statementDay || daysAfterStatement != other.daysAfterStatement

    /** The next unpaid occurrence, or null once a one-time bill is settled. */
    val nextDue: LocalDate? get() = if (repeat == BillRepeat.ONCE && settled >= 1) null else occurrence(settled)

    /**
     * Checks the user-entered name and amount without modifying the bill.
     *
     * @throws IllegalArgumentException if the name is blank or the amount in centavos is not positive.
     */
    fun validate() {
        require(name.isNotBlank()) { "Enter a bill name." }
        require(amountMinor > 0) { "Enter an amount above zero." }
        if (repeat == BillRepeat.STATEMENT) {
            require(statementDay in 1..31) { "Enter a statement day from 1 to 31." }
            require(daysAfterStatement in 1..MAX_DAYS_AFTER_STATEMENT) { "Enter 1 to $MAX_DAYS_AFTER_STATEMENT days after the statement." }
        }
        val widest = maxWindowDays(repeat)
        require(windowDays in 0..widest) { "Enter a billing window of 0 to $widest days." }
    }
}

const val MAX_DAYS_AFTER_STATEMENT = 60

/**
 * A new schedule starts after recorded history, so no paid or skipped date is projected again or lost.
 *
 * @throws IllegalArgumentException when [next] changes [previous]'s due dates and its first one is on or before [lastRecorded].
 */
fun requireScheduleAfterHistory(previous: Bill, next: Bill, lastRecorded: LocalDate?) {
    if (lastRecorded == null || !previous.scheduleDiffers(next)) return
    require(next.occurrence(0) > lastRecorded) {
        val month = lastRecorded.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
        "Start the new schedule after the last recorded payment on $month ${lastRecorded.day}, ${lastRecorded.year}."
    }
}

/** The widest billing window that still ends before the next one opens, in days. */
fun maxWindowDays(repeat: BillRepeat) = when (repeat) {
    BillRepeat.WEEKLY -> 6
    BillRepeat.BIWEEKLY -> 13
    BillRepeat.ONCE -> 31
    else -> 20 // keeps month-based windows clear of the previous due date
}

/** [transactionId] null means the occurrence was skipped, not paid. */
data class BillPayment(val id: Long = 0, val billId: Long, val dueOn: LocalDate,
    val transactionId: Long?, val settledAt: Instant)

data class BillOccurrence(val bill: Bill, val dueOn: LocalDate, val payment: BillPayment?) {
    val paid get() = payment != null
}

/** Confirmed bills only. Recurring occurrences are projected here and never stored. Skipped ones are omitted. */
fun billOccurrences(bills: List<Bill>, payments: List<BillPayment>, from: LocalDate, to: LocalDate): List<BillOccurrence> {
    val byBill = payments.groupBy { it.billId }
    return bills.filter { it.status == TransactionStatus.CONFIRMED }.flatMap { bill ->
        val made = byBill[bill.id].orEmpty().associateBy { it.dueOn }
        var low = 0
        var high = 1
        if (bill.repeat == BillRepeat.ONCE) low = if (bill.startsOn < from) 1 else 0
        else {
            while (bill.occurrence(high) < from && high < Int.MAX_VALUE / 2) high *= 2
            while (low < high) {
                val middle = low + (high - low) / 2
                if (bill.occurrence(middle) < from) low = middle + 1 else high = middle
            }
        }
        val scheduled = generateSequence(low) { it + 1 }.take(if (bill.repeat == BillRepeat.ONCE) 1 - low else Int.MAX_VALUE - low).map { n -> n to bill.occurrence(n) }
            .takeWhile { it.second <= to }
            .mapNotNull { (n, due) ->
                val payment = made[due]
                when {
                    n < bill.settled && payment == null -> null
                    payment != null && payment.transactionId == null -> null
                    else -> BillOccurrence(bill, due, payment)
                }
            }.toList()
        val scheduledDates = scheduled.mapTo(mutableSetOf()) { it.dueOn }
        (scheduled + made.values.asSequence().filter { it.dueOn in from..to && it.dueOn !in scheduledDates }
            .filter { it.transactionId != null }
            .map { BillOccurrence(bill, it.dueOn, it) }.toList())
    }.sortedWith(compareBy({ it.dueOn }, { it.bill.name.lowercase() }))
}

data class BillDue(val bill: Bill, val dueOn: LocalDate)

data class UpcomingBills(val overdue: List<BillDue>, val thisWeek: List<BillDue>, val later: List<BillDue>) {
    val all get() = overdue + thisWeek + later
}

/** One entry per confirmed bill, at its next unpaid occurrence. This week is today through today + 6. */
fun upcoming(bills: List<Bill>, today: LocalDate): UpcomingBills {
    val due = bills.filter { it.status == TransactionStatus.CONFIRMED }
        .mapNotNull { bill -> bill.nextDue?.let { BillDue(bill, it) } }
        .sortedWith(compareBy({ it.dueOn }, { it.bill.name.lowercase() }))
    val weekEnd = today.plus(6, DateTimeUnit.DAY)
    return UpcomingBills(
        overdue = due.filter { it.dueOn < today },
        thisWeek = due.filter { it.dueOn >= today && it.dueOn <= weekEnd },
        later = due.filter { it.dueOn > weekEnd },
    )
}

/** Overdue confirmed bills plus detections awaiting review: what the Bills tab badges. */
fun billsNeedingAttention(bills: List<Bill>, today: LocalDate): Int =
    upcoming(bills, today).overdue.size + bills.count { it.status == TransactionStatus.NEEDS_REVIEW }

/** The next 30 days of unpaid bills, plus what is already late. Overdue is kept out of the 30-day total. */
data class BillSummary(val dueSoonMinor: Long, val dueSoonCount: Int, val next: BillDue?, val overdueMinor: Long, val overdueCount: Int)

/**
 * Totals supplied this-week and later entries due by [today] plus 30 days, inclusive, in centavos.
 * Overdue entries are totaled separately; the first qualifying entry is the next bill, or null.
 * Counts each supplied entry once rather than projecting further recurrences.
 */
fun UpcomingBills.summary(today: LocalDate): BillSummary {
    val soon = (thisWeek + later).filter { it.dueOn <= today.plus(30, DateTimeUnit.DAY) }
    return BillSummary(soon.sumOf { it.bill.amountMinor }, soon.size, soon.firstOrNull(),
        overdue.sumOf { it.bill.amountMinor }, overdue.size)
}

/** All unlinked expenses, newest first, for choosing a bill payment outside the suggestions. */
fun billPaymentHistory(transactions: List<Transaction>, payments: List<BillPayment>): List<Transaction> {
    val linked = payments.mapNotNull { it.transactionId }.toSet()
    return transactions.asSequence()
        .filter { it.type == TransactionType.EXPENSE && it.id !in linked && it.currency == Currencies.DEFAULT }
        .sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.id })
        .toList()
}

/**
 * Expenses not already linked in [payments], dated 10 days before the billing window to 3 days after [due], inclusive
 * in [zone], with the same amount or a title containing the bill name ignoring case. All statuses qualify.
 * Returns at most [limit] matches: exact amount ranks first, then title match, then nearness to [due].
 *
 * @throws IllegalArgumentException if [limit] is negative.
 */
fun paymentCandidates(bill: Bill, due: LocalDate, transactions: List<Transaction>,
    payments: List<BillPayment>, zone: TimeZone = TimeZone.currentSystemDefault(), limit: Int = 3): List<Transaction> {
    val linked = payments.mapNotNull { it.transactionId }.toSet()
    val from = bill.windowStart(due).minus(10, DateTimeUnit.DAY)
    val to = due.plus(3, DateTimeUnit.DAY)
    fun Transaction.day() = occurredAt.toLocalDateTime(zone).date
    return transactions.asSequence()
        .filter { it.type == TransactionType.EXPENSE && it.id !in linked && it.currency == Currencies.DEFAULT && it.day() in from..to }
        .map { it to (it.amountMinor == bill.amountMinor) }
        .map { (t, exact) -> Triple(t, exact, t.title.contains(bill.name, ignoreCase = true)) }
        .filter { (_, exact, named) -> exact || named }
        .sortedWith(compareBy({ !it.second }, { !it.third }, { kotlin.math.abs(it.first.day().toEpochDays() - due.toEpochDays()) }))
        .map { it.first }.take(limit).toList()
}
