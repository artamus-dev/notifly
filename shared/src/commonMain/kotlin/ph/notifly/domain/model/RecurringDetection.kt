package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * A repeating charge found in confirmed expenses. Computed on demand and never stored: only a dismissal
 * is persisted, and approving creates an ordinary confirmed [Bill].
 */
data class RecurringSuggestion(
    val key: String,
    val name: String,
    val repeat: BillRepeat,
    /** The latest charge, net of refunds, in centavos. */
    val amountMinor: Long,
    val lowMinor: Long,
    val highMinor: Long,
    val lastOn: LocalDate,
    /** The next occurrences from today, at most three. */
    val nextDates: List<LocalDate>,
    val charges: Int,
    val datesVary: Boolean,
    val category: String,
    val accountId: Long,
) {
    val amountVaries get() = lowMinor != highMinor

    /** The bill approving this suggestion creates, due on the first previewed date. */
    fun toBill(now: Instant) = Bill(name = name, amountMinor = amountMinor, category = category, accountId = accountId,
        startsOn = nextDates.first(), repeat = repeat, status = TransactionStatus.CONFIRMED, createdAt = now)
}

/** A confirmed recurring [bill] whose latest matching charge differs from its amount. Nothing changes until the person approves. */
data class PriceChange(val bill: Bill, val chargedMinor: Long, val chargedOn: LocalDate) {
    val key get() = priceChangeKey(bill.id, chargedMinor)
}

fun recurringKey(merchantKey: String, repeat: BillRepeat) = "$merchantKey|${repeat.name}"
fun priceChangeKey(billId: Long, chargedMinor: Long) = "price|$billId|$chargedMinor"

private data class Charge(val transaction: Transaction, val on: LocalDate, val netMinor: Long)

private fun BillRepeat.step(on: LocalDate, n: Int) = when (this) {
    BillRepeat.WEEKLY -> on.plus(n, DateTimeUnit.WEEK)
    BillRepeat.MONTHLY -> on.plus(n, DateTimeUnit.MONTH)
    BillRepeat.YEARLY -> on.plus(n, DateTimeUnit.YEAR)
    BillRepeat.ONCE -> on
}

/** Days the next charge may land from its calendar date and still count as the same schedule. */
private fun BillRepeat.tolerance() = when (this) { BillRepeat.WEEKLY -> 1; BillRepeat.MONTHLY -> 3; else -> 7 }
private fun BillRepeat.minimumCharges() = if (this == BillRepeat.YEARLY) 2 else 3
private val detectable = listOf(BillRepeat.WEEKLY, BillRepeat.MONTHLY, BillRepeat.YEARLY)

/**
 * Confirmed PHP expenses by merchant key, oldest first, one per day. Charges that were shared with a debt, or
 * refunded in full, are left out; a partial refund lowers the net amount instead.
 */
private fun chargesByMerchant(transactions: List<Transaction>, refunds: List<PurchaseRefund>, shares: List<PurchaseShare>, zone: TimeZone,
                              excluded: Set<Long> = emptySet()): Map<String, List<Charge>> {
    val shared = shares.map { it.purchaseId }.toSet()
    val refunded = refunds.groupBy { it.purchaseId }.mapValues { (_, rows) -> rows.sumOf { it.personalMinor + it.friendMinor } }
    return transactions.asSequence()
        .filter { it.status == TransactionStatus.CONFIRMED && it.type == TransactionType.EXPENSE && it.currency == "PHP" && it.id !in shared && it.id !in excluded }
        .mapNotNull { t ->
            val key = merchantKey(t.title) ?: return@mapNotNull null
            val net = t.amountMinor - (refunded[t.id] ?: 0L)
            if (net <= 0L) null else key to Charge(t, t.occurredAt.toLocalDateTime(zone).date, net)
        }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, rows) -> rows.sortedWith(compareBy({ it.on }, { it.transaction.id })).distinctBy { it.on } }
}

/**
 * Suggests recurring bills from confirmed history. A merchant needs 3 charges on a weekly or monthly rhythm
 * (2 yearly) with the latest ones on schedule, amounts within a quarter of the highest, and no confirmed or
 * pending bill of that name. Charges in [paid] (already settling a bill or debt) are ignored, so a loan or
 * bill payment is not suggested again. Dismissed keys are skipped. Weekly, monthly and yearly are the only schedules a bill has.
 */
fun recurringSuggestions(transactions: List<Transaction>, refunds: List<PurchaseRefund>, shares: List<PurchaseShare>,
                         bills: List<Bill>, dismissed: Set<String>, today: LocalDate, zone: TimeZone,
                         paid: Set<Long> = emptySet()): List<RecurringSuggestion> {
    val billed = bills.map { normalizeMerchant(it.name) }.toSet()
    return chargesByMerchant(transactions, refunds, shares, zone, paid).mapNotNull { (key, rows) ->
        if (key in billed) return@mapNotNull null
        detectable.firstNotNullOfOrNull { repeat -> suggestion(key, repeat, rows, today)?.takeIf { it.key !in dismissed } }
    }.sortedWith(compareBy({ it.nextDates.first() }, { it.name.lowercase() }))
}

private fun suggestion(key: String, repeat: BillRepeat, rows: List<Charge>, today: LocalDate): RecurringSuggestion? {
    var start = rows.size - 1
    while (start > 0 && kotlin.math.abs(rows[start].on.toEpochDays() - repeat.step(rows[start - 1].on, 1).toEpochDays()) <= repeat.tolerance()) start--
    val run = rows.subList(start, rows.size)
    if (run.size < repeat.minimumCharges()) return null
    val last = run.last()
    if (repeat.step(last.on, 2) < today) return null
    val low = run.minOf { it.netMinor }
    val high = run.maxOf { it.netMinor }
    if ((high - low) * 4 > high) return null
    // The preview is anchored on its first date so the bill an approval creates repeats on exactly these dates.
    val first = generateSequence(1) { it + 1 }.map { repeat.step(last.on, it) }.first { it >= today }
    val upcoming = (0..2).map { repeat.step(first, it) }
    return RecurringSuggestion(
        key = recurringKey(key, repeat), name = last.transaction.title.trim(), repeat = repeat, amountMinor = last.netMinor,
        lowMinor = low, highMinor = high, lastOn = last.on, nextDates = upcoming, charges = run.size,
        datesVary = run.withIndex().any { (i, c) -> c.on != repeat.step(run.first().on, i) },
        category = last.transaction.category, accountId = last.transaction.accountId,
    )
}

/**
 * Confirmed recurring bills whose latest matching charge since the bill started differs from the bill's amount.
 * The match is by merchant key against the bill's name, so a bill and its charges must share a name.
 */
fun priceChanges(transactions: List<Transaction>, refunds: List<PurchaseRefund>, shares: List<PurchaseShare>,
                 bills: List<Bill>, dismissed: Set<String>, zone: TimeZone): List<PriceChange> {
    val charges = chargesByMerchant(transactions, refunds, shares, zone)
    return bills.filter { it.status == TransactionStatus.CONFIRMED && it.repeat != BillRepeat.ONCE && it.replacedByDebtId == null }.mapNotNull { bill ->
        val latest = charges[normalizeMerchant(bill.name)]?.lastOrNull()?.takeIf { it.on >= bill.startsOn } ?: return@mapNotNull null
        PriceChange(bill, latest.netMinor, latest.on).takeIf { latest.netMinor != bill.amountMinor && it.key !in dismissed }
    }
}
