package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import ph.notifly.domain.model.*
import kotlin.time.Instant

enum class NetItemKind { ACCOUNT, CARD, DEBT_I_OWE, DEBT_OWED_TO_ME }

/**
 * One financial account or debt that a net position adds up. [coveredFrom] is when it starts to count: an
 * account's balance checkpoint, else its first counted transaction; a debt's creation. Null means never yet,
 * as for an account with neither a set balance nor a confirmed transaction.
 */
data class NetItem(val key: String, val name: String, val kind: NetItemKind, val coveredFrom: Instant?,
                   val archived: Boolean = false, val locked: Boolean = false)

/** The net position at the end of [date]. [values] holds signed amounts for the items covered then, keyed by [NetItem.key]. */
data class NetPoint(val date: LocalDate, val values: Map<String, Long>, val itemCount: Int) {
    val totalMinor: Long get() = values.values.sum()
    val partial: Boolean get() = values.size < itemCount
}

/** What changed from [from] to the last point, counting only the [items] covered on both dates. */
data class NetChange(val from: LocalDate, val changeMinor: Long, val items: Int)

data class NetPositionTrend(val items: List<NetItem>, val points: List<NetPoint>) {
    /** Points with at least one covered item; earlier dates have nothing to show. */
    val shown: List<NetPoint> get() = points.filter { it.values.isNotEmpty() }

    /** Like-for-like change from the first shown point to the last, so an item that starts counting never reads as growth. */
    val change: NetChange? get() {
        val first = shown.firstOrNull() ?: return null
        val last = shown.last()
        if (first == last) return null
        val keys = first.values.keys.intersect(last.values.keys).takeIf { it.isNotEmpty() } ?: return null
        return NetChange(first.date, keys.sumOf { last.values.getValue(it) - first.values.getValue(it) }, keys.size)
    }
}

/** Month-ends of the [months] months before [today]'s, oldest first, then [today]. */
internal fun netTrendDates(today: LocalDate, months: Int): List<LocalDate> {
    val firstOfMonth = LocalDate(today.year, today.month, 1)
    return (months downTo 1).map { firstOfMonth.minus(it - 1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY) } + today
}

/** End of [date] for past points. Today has no upper bound, so its point matches the account tiles and the Debts screen. */
private fun cutoffs(dates: List<LocalDate>, today: LocalDate, zone: TimeZone) =
    dates.map { if (it >= today) END_OF_TIME else it.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone) }

private val END_OF_TIME = Instant.fromEpochMilliseconds(Long.MAX_VALUE)

private fun touches(row: Transaction, account: Account) = row.accountId == account.id || row.toAccountId == account.id

/** When [balance]'s estimate starts to vouch for it: its set balance, else its first counted row; null when it has neither. */
internal fun accountCoveredFrom(balance: AccountBalance, rows: List<Transaction>): Instant? =
    balance.manual?.setAt ?: rows.filter { touches(it, balance.account) && countsToward(it, balance.account) }.minOfOrNull { it.occurredAt }

/**
 * [balance]'s estimate (debt, for a card) at each of [cutoffs], walking back from today's estimate through the rows
 * that count toward it; null where the account is not covered yet.
 */
internal fun accountEstimatesAt(balance: AccountBalance, rows: List<Transaction>, cutoffs: List<Instant>): List<Long?> {
    val account = balance.account
    val counted = rows.filter { touches(it, account) && countsToward(it, account) }
    val from = accountCoveredFrom(balance, rows)
    return cutoffs.map { cutoff ->
        if (from == null || from >= cutoff) null
        else balance.estimate - account.balanceDelta(counted.filter { it.occurredAt >= cutoff }.sumOf { accountMovement(it, account) })
    }
}

/** [balance]'s estimate at the end of each of the last [months] months and today, oldest first; null before it is covered. */
fun accountTrend(balance: AccountBalance, rows: List<Transaction>, today: LocalDate, zone: TimeZone, months: Int = 12): List<Pair<LocalDate, Long?>> {
    val dates = netTrendDates(today, months)
    return dates.zip(accountEstimatesAt(balance, rows, cutoffs(dates, today, zone)))
}

/**
 * The person's net position at the end of each of the last [months] months and today. Accounts count from their
 * coverage start, archived and locked ones included, with card debt subtracted. Debts count from when they were added:
 * what is left to pay on one the person owes is subtracted, and what is owed to them is added. A debt billed to a card
 * is left out because the card's debt already holds it. Only confirmed PHP transactions count, as for the account tiles.
 */
fun netPositionTrend(accounts: List<Account>, rows: List<Transaction>, debts: List<Debt>, links: List<DebtPayment>,
                     today: LocalDate, zone: TimeZone, shares: List<PurchaseShare> = emptyList(),
                     refunds: List<PurchaseRefund> = emptyList(), months: Int = 12): NetPositionTrend {
    val dates = netTrendDates(today, months)
    val cutoffs = cutoffs(dates, today, zone)
    val balances = accountBalances(accounts, rows)
    val tracked = debts.filter { !it.billedToCard }
    val items = balances.map { b ->
        NetItem("a:${b.account.id}", b.account.name, if (b.account.type == AccountType.CARD) NetItemKind.CARD else NetItemKind.ACCOUNT,
            accountCoveredFrom(b, rows), b.account.archived, b.account.excludedFromBalance)
    } + tracked.map { d ->
        NetItem("d:${d.id}", d.name, if (d.direction == DebtDirection.I_OWE) NetItemKind.DEBT_I_OWE else NetItemKind.DEBT_OWED_TO_ME, d.createdAt)
    }
    val accountValues = balances.map { b ->
        accountEstimatesAt(b, rows, cutoffs).map { estimate -> estimate?.let { if (b.account.type == AccountType.CARD) -it else it } }
    }
    val occurredAt = rows.associate { it.id to it.occurredAt }
    val points = dates.indices.map { i ->
        val cutoff = cutoffs[i]
        val values = LinkedHashMap<String, Long>()
        balances.forEachIndexed { a, b -> accountValues[a][i]?.let { values["a:${b.account.id}"] = it } }
        if (tracked.any { it.createdAt < cutoff }) {
            val before = rows.filter { it.occurredAt < cutoff }
            val refunded = refunds.filter { r -> occurredAt[r.refundTransactionId]?.let { it < cutoff } == true }
            debtStatuses(tracked, links, before, dates[i], shares, refunded).forEach { s ->
                val debt = s.debt
                if (debt.createdAt >= cutoff) return@forEach
                val left = if (debt.paidOffAt?.let { it < cutoff } == true) 0L else s.remainingMinor.coerceAtLeast(0L)
                values["d:${debt.id}"] = if (debt.direction == DebtDirection.I_OWE) -left else left
            }
        }
        NetPoint(dates[i], values, items.size)
    }
    return NetPositionTrend(items, points)
}
