package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * What the debt costs as entered: principal + fee + interest. Null when the sum doesn't fit a Long.
 * Interest is only what the total holds beyond the principal and an in-total fee, so zero can mean none was entered.
 */
val Debt.totalCostMinor: Long? get() = addOrNull(principalMinor, feeMinor)?.let { addOrNull(it, interestMinor) }

/**
 * The installments still to pay, oldest first, from money paid so far. The last installment takes whatever the total
 * holds beyond the others, and a partly paid one shows only its unpaid part, so the amounts sum exactly to
 * [DebtStatus.remainingMinor]. Empty for open balances, shared purchases and paid-off debts.
 */
fun DebtStatus.remainingInstallments(): List<InstallmentDue> {
    val each = debt.installmentMinor ?: return emptyList()
    val count = debt.installmentCount ?: return emptyList()
    if (debt.kind != DebtKind.INSTALLMENT || debt.firstDueOn == null || count <= 0 || sharedPurchase || paidOff) return emptyList()
    val total = debt.totalPayableMinor
    fun owedThrough(k: Int): Long = when {
        k < 0 -> 0
        k == count - 1 || each > total / (k + 1) -> total
        else -> each * (k + 1)
    }
    return (0 until count).mapNotNull { k ->
        val amount = owedThrough(k) - maxOf(paidMinor, owedThrough(k - 1))
        if (amount > 0) InstallmentDue(k, debt.dueOn(k), amount) else null
    }
}

/** Consecutive equal amounts as (count, amount), e.g. 10 × ₱1,850 then 1 × ₱1,853. */
fun List<InstallmentDue>.amountRuns(): List<Pair<Int, Long>> {
    val runs = mutableListOf<Pair<Int, Long>>()
    for (due in this) {
        val last = runs.lastOrNull()
        if (last != null && last.second == due.amountMinor) runs[runs.lastIndex] = last.first + 1 to last.second
        else runs += 1 to due.amountMinor
    }
    return runs
}

enum class PayoffOrder { SMALLEST_FIRST, COSTLIEST_FIRST }

/** Why a debt you owe can't join a payoff scenario: its terms don't say when money is due. */
enum class PayoffExclusion { OPEN_BALANCE, CARD_PLAN, SHARED_PURCHASE, INCOMPLETE_SCHEDULE }

data class PayoffCandidates(val eligible: List<DebtStatus>, val excluded: List<Pair<DebtStatus, PayoffExclusion>>)

/** Unpaid debts you owe, split into those with a full schedule and those left out with a reason. */
fun payoffCandidates(statuses: List<DebtStatus>): PayoffCandidates {
    val owing = statuses.filter { it.debt.direction == DebtDirection.I_OWE && !it.paidOff && it.remainingMinor > 0 }
        .sortedBy { it.debt.name.lowercase() }
    val reasons = owing.associateWith { s ->
        when {
            s.sharedPurchase -> PayoffExclusion.SHARED_PURCHASE
            s.debt.billedToCard -> PayoffExclusion.CARD_PLAN
            s.debt.kind == DebtKind.OPEN -> PayoffExclusion.OPEN_BALANCE
            s.remainingInstallments().isEmpty() -> PayoffExclusion.INCOMPLETE_SCHEDULE
            else -> null
        }
    }
    return PayoffCandidates(owing.filter { reasons[it] == null }, owing.mapNotNull { s -> reasons[s]?.let { s to it } })
}

/** [paidOffIn] maps debt ID to the first day of the month its balance reaches zero; a debt past the limit has none. */
data class PayoffResult(val order: List<Long>, val paidOffIn: Map<Long, LocalDate>) {
    val debtFreeIn: LocalDate? get() = if (order.all { it in paidOffIn }) paidOffIn.values.maxOrNull() else null
}

/**
 * A hypothetical month-by-month payoff, starting this month from what is left today; nothing is saved.
 * Each month every installment due that month is paid as scheduled, overdue ones in the first month. Without [order]
 * that is all: the current schedule. With one, [extraMonthlyMinor] plus the scheduled payments of debts already
 * cleared go to the first unpaid debt in that order, shortening it from the end. Interest is never recalculated:
 * totals are what the person entered, and any rebate for paying early is unknown.
 */
fun simulatePayoff(eligible: List<DebtStatus>, today: LocalDate, extraMonthlyMinor: Long = 0, order: PayoffOrder? = null): PayoffResult {
    require(extraMonthlyMinor >= 0) { "Extra can't be negative." }
    val queue = payoffOrder(eligible, order ?: PayoffOrder.SMALLEST_FIRST, today)
    val schedules = eligible.associate { it.debt.id to it.remainingInstallments() }
    val left = schedules.mapValues { (_, dues) -> dues.fold(0L) { sum, due -> addOrNull(sum, due.amountMinor) ?: Long.MAX_VALUE } }.toMutableMap()
    val paidOffIn = mutableMapOf<Long, LocalDate>()
    // Schedules are in date order, so each month reads on from where the last one stopped.
    val next = schedules.keys.associateWith { 0 }.toMutableMap()
    val start = LocalDate(today.year, today.month, 1)
    var month = 0
    while (left.values.any { it > 0 } && month < MAX_PAYOFF_MONTHS) {
        val from = start.plus(month, DateTimeUnit.MONTH)
        val until = from.plus(1, DateTimeUnit.MONTH)
        var pool = if (order == null) 0L else extraMonthlyMinor
        for ((id, dues) in schedules) {
            var scheduled = 0L
            var i = next.getValue(id)
            while (i < dues.size && dues[i].dueOn < until) scheduled = addOrNull(scheduled, dues[i++].amountMinor) ?: Long.MAX_VALUE
            next[id] = i
            val pay = minOf(scheduled, left.getValue(id))
            left[id] = left.getValue(id) - pay
            if (order != null) pool = addOrNull(pool, scheduled - pay) ?: Long.MAX_VALUE
        }
        for (id in queue) {
            if (pool == 0L) break
            val take = minOf(pool, left.getValue(id))
            left[id] = left.getValue(id) - take
            pool -= take
        }
        left.forEach { (id, amount) -> if (amount == 0L && id !in paidOffIn) paidOffIn[id] = from }
        month++
    }
    return PayoffResult(queue, paidOffIn)
}

// Every schedule ends within 600 monthly payments; the margin covers a first due date set years ahead.
private const val MAX_PAYOFF_MONTHS = 1_200

/** Debt IDs in [order]. Cost is the stated extra cost per peso borrowed per day of the term; ties go to the smaller balance, then the name. */
fun payoffOrder(eligible: List<DebtStatus>, order: PayoffOrder, today: LocalDate): List<Long> {
    val smallest = compareBy<DebtStatus>({ it.remainingMinor }, { it.debt.name.lowercase() })
    val comparator = when (order) {
        PayoffOrder.SMALLEST_FIRST -> smallest
        PayoffOrder.COSTLIEST_FIRST -> Comparator<DebtStatus> { a, b ->
            compareFractions(b.debt.extraCostMinor, costBase(b.debt), a.debt.extraCostMinor, costBase(a.debt))
        }.then(smallest)
    }
    return eligible.sortedWith(comparator).map { it.debt.id }
}

/** Principal × term days, saturating: only debts over ₱4 trillion lose ranking precision. */
private fun costBase(debt: Debt): Long {
    val count = debt.installmentCount ?: return Long.MAX_VALUE
    val first = debt.firstDueOn ?: return Long.MAX_VALUE
    val start = if (debt.repeat == BillRepeat.WEEKLY) first.minus(1, DateTimeUnit.WEEK) else first.minus(1, DateTimeUnit.MONTH)
    val days = start.daysUntil(debt.dueOn(count - 1)).toLong().coerceAtLeast(1)
    return if (debt.principalMinor > Long.MAX_VALUE / days) Long.MAX_VALUE else debt.principalMinor * days
}

/** Compares a/b with c/d exactly for a, c ≥ 0 and b, d > 0, without multiplying. */
internal tailrec fun compareFractions(a: Long, b: Long, c: Long, d: Long): Int {
    val q1 = a / b
    val q2 = c / d
    if (q1 != q2) return q1.compareTo(q2)
    val r1 = a % b
    val r2 = c % d
    if (r1 == 0L || r2 == 0L) return r1.compareTo(r2)
    return compareFractions(d, r2, b, r1)
}

private fun addOrNull(a: Long, b: Long): Long? = if (b > 0 && a > Long.MAX_VALUE - b) null else a + b
