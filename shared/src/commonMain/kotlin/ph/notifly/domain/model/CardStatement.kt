package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/** What a card's bank asked for one billing cycle, entered or confirmed by the person. Money in centavos. */
data class CardStatement(
    val id: Long = 0,
    val cardAccountId: Long,
    val closingOn: LocalDate,
    val closingBalanceMinor: Long,
    val minimumDueMinor: Long,
    val dueOn: LocalDate,
)

/**
 * What a bank's notice said about a card's statement, waiting for the person to confirm it. It counts nowhere until
 * then. A null field means the notice didn't say; it is never guessed. [noticedOn] is the day the notice was posted.
 */
data class StatementDraft(
    val id: Long = 0,
    val cardAccountId: Long,
    val closingOn: LocalDate?,
    val closingBalanceMinor: Long?,
    val minimumDueMinor: Long?,
    val dueOn: LocalDate?,
    val noticedOn: LocalDate,
    val sourceApp: String,
) {
    private val undated get() = closingOn == null && dueOn == null

    /** No date is stated twice, and a closing and due date from different notices fit one billing cycle. */
    private fun completes(other: StatementDraft): Boolean {
        if ((closingOn != null && other.closingOn != null) || (dueOn != null && other.dueOn != null)) return false
        val closing = closingOn ?: other.closingOn ?: return true
        val due = dueOn ?: other.dueOn ?: return true
        // The next cycle's due date is at least 29 days after this closing date.
        return closing.daysUntil(due) in 1..27
    }

    private fun sharesDate(closing: LocalDate?, due: LocalDate?): Boolean =
        (dueOn != null && dueOn == due) || (closingOn != null && closingOn == closing)

    /** At least one figure agrees and none differs; a figure either side left out decides nothing. */
    private fun agrees(balance: Long?, minimum: Long?): Boolean {
        val stated = listOf(closingBalanceMinor to balance, minimumDueMinor to minimum).filter { (a, b) -> a != null && b != null }
        return stated.isNotEmpty() && stated.all { (a, b) -> a == b }
    }

    /**
     * Whether [other] is a repeat of this notice: a shared date or, when their dates only complete each other,
     * the same figures within one billing cycle.
     */
    fun repeats(other: StatementDraft): Boolean = cardAccountId == other.cardAccountId &&
        (sharesDate(other.closingOn, other.dueOn) || (completes(other) &&
            agrees(other.closingBalanceMinor, other.minimumDueMinor) && noticedOn.daysUntil(other.noticedOn) in -27..27))

    /** Whether this notice is about the already saved [statement], by the same rule as [repeats]. */
    fun isFor(statement: CardStatement): Boolean = cardAccountId == statement.cardAccountId &&
        (sharesDate(statement.closingOn, statement.dueOn) || (undated &&
            agrees(statement.closingBalanceMinor, statement.minimumDueMinor) && statement.closingOn.daysUntil(noticedOn) in 0..27))

    /** Keeps this draft's figures and takes only the missing ones from [other]. */
    fun filledFrom(other: StatementDraft): StatementDraft = copy(closingOn = closingOn ?: other.closingOn,
        closingBalanceMinor = closingBalanceMinor ?: other.closingBalanceMinor,
        minimumDueMinor = minimumDueMinor ?: other.minimumDueMinor, dueOn = dueOn ?: other.dueOn)
}

/** How an older statement ended once the next statement day passed; its unpaid part is in the next statement. */
enum class StatementOutcome { DUE, PAID, PARTLY_PAID, UNPAID }

/**
 * A statement with its statement payments: confirmed transfers into the card dated after [CardStatement.closingOn]
 * and no later than [paymentsThrough]. Only a [current] statement can still be due.
 */
data class StatementStatus(
    val statement: CardStatement,
    val paidMinor: Long,
    val paymentsThrough: LocalDate,
    val current: Boolean,
) {
    val stillDueMinor: Long get() = (statement.closingBalanceMinor - paidMinor).coerceAtLeast(0L)
    val minimumMet: Boolean get() = paidMinor >= statement.minimumDueMinor
    val outcome: StatementOutcome get() = when {
        stillDueMinor == 0L -> StatementOutcome.PAID
        current -> StatementOutcome.DUE
        paidMinor > 0L -> StatementOutcome.PARTLY_PAID
        else -> StatementOutcome.UNPAID
    }
    fun overdue(today: LocalDate): Boolean = current && stillDueMinor > 0L && today > statement.dueOn
}

/** @throws IllegalArgumentException with a person-readable message when the entered statement doesn't add up. */
fun CardStatement.validate(today: LocalDate) {
    require(closingOn <= today) { "The closing date can't be in the future." }
    require(closingBalanceMinor >= 0) { "Enter a closing balance of ₱0 or more." }
    require(minimumDueMinor >= 0) { "Enter a minimum due of ₱0 or more." }
    require(minimumDueMinor <= closingBalanceMinor) { "The minimum due can't be more than the closing balance." }
    require(dueOn > closingOn) { "The due date must be after the closing date." }
}

private fun LocalDate.monthsLater(months: Int): LocalDate = LocalDate(year, month, 1).plus(months, DateTimeUnit.MONTH)

/** The statement day after [closingOn]; a card whose statement day was cleared keeps its last cycle. */
fun nextStatementDay(closingOn: LocalDate, statementDay: Int?): LocalDate {
    val next = closingOn.monthsLater(1)
    return billingDate(next.year, next.month.number, statementDay ?: closingOn.day)
}

/** The latest [statementDay] on or before [today]. */
fun suggestedClosingOn(statementDay: Int, today: LocalDate): LocalDate {
    val thisMonth = billingDate(today.year, today.month.number, statementDay)
    if (thisMonth <= today) return thisMonth
    val previous = today.monthsLater(-1)
    return billingDate(previous.year, previous.month.number, statementDay)
}

/** The first [dueDay] strictly after [closingOn], or null when the card has no due day. */
fun suggestedDueOn(closingOn: LocalDate, dueDay: Int?): LocalDate? {
    if (dueDay == null) return null
    val sameMonth = billingDate(closingOn.year, closingOn.month.number, dueDay)
    if (sameMonth > closingOn) return sameMonth
    val next = closingOn.monthsLater(1)
    return billingDate(next.year, next.month.number, dueDay)
}

/** Statements of [card], newest first, each with what was paid inside its window. Nothing is stored: edit a payment and this changes. */
fun statementStatuses(
    card: Account,
    statements: List<CardStatement>,
    rows: List<Transaction>,
    today: LocalDate,
    zone: TimeZone,
): List<StatementStatus> {
    val payments = rows.filter {
        it.type == TransactionType.TRANSFER && it.status == TransactionStatus.CONFIRMED && it.currency == "PHP" &&
            it.toAccountId == card.id && it.accountId != card.id
    }.map { it.occurredAt.toLocalDateTime(zone).date to it.amountMinor }
    val newestFirst = statements.filter { it.cardAccountId == card.id }.sortedByDescending { it.closingOn }
    return newestFirst.mapIndexed { i, statement ->
        val computed = nextStatementDay(statement.closingOn, card.statementDate)
        val newer = newestFirst.getOrNull(i - 1)
        val through = if (newer == null) computed else minOf(computed, newer.closingOn)
        StatementStatus(
            statement = statement,
            paidMinor = payments.filter { (date, _) -> date > statement.closingOn && date <= through }.sumOf { it.second },
            paymentsThrough = through,
            current = i == 0 && today <= computed,
        )
    }
}

/** Card account ID to its current statement; cards with no current statement are omitted. */
fun currentStatements(
    accounts: List<Account>,
    statements: List<CardStatement>,
    rows: List<Transaction>,
    today: LocalDate,
    zone: TimeZone,
): Map<Long, StatementStatus> {
    val byCard = statements.groupBy { it.cardAccountId }
    val paymentsByCard = rows.filter { it.type == TransactionType.TRANSFER }.groupBy { it.toAccountId }
    val cards = accounts.filter { it.type == AccountType.CARD && byCard.containsKey(it.id) }
    return cards.mapNotNull { card ->
        statementStatuses(card, byCard.getValue(card.id), paymentsByCard[card.id].orEmpty(), today, zone).firstOrNull { it.current }?.let { card.id to it }
    }.toMap()
}
