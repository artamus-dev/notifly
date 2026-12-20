package ph.notifly.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.domain.model.BudgetGroup
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.FinancialConfiguration
import ph.notifly.domain.model.PayPeriod
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.Rollover
import ph.notifly.domain.model.RolloverPolicy
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.carryInto
import ph.notifly.domain.model.inCurrency
import ph.notifly.domain.model.frozen
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.periodOn
import ph.notifly.domain.model.satAdd

/** One budget this period: [effectiveMinor] is the effective limit (see GLOSSARY.md), the limit plus carry-over. */
data class BudgetStanding(val limitMinor: Long, val carryMinor: Long, val spentMinor: Long) {
    val effectiveMinor: Long get() = satAdd(limitMinor, carryMinor)
}

data class BudgetProgress(
    val period: PayPeriod,
    val cadence: BudgetCadence,
    val spend: MonthInsights,
    val cap: BudgetStanding?,
    val categories: Map<Long, BudgetStanding>,
    val groups: Map<Long, BudgetStanding>,
)

/** Sorted epoch days with prefix sums, so any period's spending is two binary searches. */
private class DailySpend(totals: Map<Long, Long>) {
    private val days = totals.keys.sorted().toLongArray()
    private val prefix = LongArray(days.size + 1).also { p -> days.forEachIndexed { i, d -> p[i + 1] = p[i] + totals.getValue(d) } }

    private fun firstAtOrAfter(day: Long): Int {
        var lo = 0
        var hi = days.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (days[mid] < day) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun between(start: LocalDate, nextExclusive: LocalDate): Long =
        prefix[firstAtOrAfter(nextExclusive.toEpochDays())] - prefix[firstAtOrAfter(start.toEpochDays())]
}

private val NO_SPEND = DailySpend(emptyMap())

/** Callers pass [rows] without debt disbursements. Only confirmed peso rows count; transfer fees count as spending. */
fun budgetProgress(
    rows: List<Transaction>,
    categories: List<Category>,
    groups: List<BudgetGroup>,
    config: FinancialConfiguration,
    paySchedule: PaySchedule?,
    today: LocalDate,
    zone: TimeZone,
    carryCutoff: LocalDate? = null,
): BudgetProgress {
    val pesos = rows.inCurrency()
    val schedule = config.period.schedule(paySchedule)
    val period = schedule.periodOn(today)
    val parentOf = categoryTree(categories).parentOf
    val spend = periodInsights(pesos, period.start, period.next, today, zone, parentOf)
    // A period change freezes only old periods ended by the new period's start; later ones are counted in the new period.
    val cut = minOf(period.start, carryCutoff ?: period.start)

    val budgeted = categories.filter { it.type == TransactionType.EXPENSE && it.parentId == null && it.budgetMinor != null }
    val namesById = categories.associate { it.id to it.name }
    val groupLimits = groups.mapNotNull { g -> g.limit(config.plannedIncomeMinor)?.let { g to it } }

    val earliest = (listOf(config.capRollover) + budgeted.map { it.rollover } + groupLimits.map { it.first.rollover })
        .filter { it.policy != RolloverPolicy.RESET }.mapNotNull { it.start }.minOrNull()
    var total = NO_SPEND
    var byName = emptyMap<String, DailySpend>()
    if (earliest != null) {
        val dated = pesos.confirmedByDate(zone).filter { (date, t) -> t.type == TransactionType.EXPENSE && date >= earliest && date < cut }
        fun series(entries: List<Pair<LocalDate, Transaction>>) =
            DailySpend(entries.groupBy({ it.first.toEpochDays() }, { it.second.amountMinor }).mapValues { it.value.sum() })
        total = series(dated)
        byName = dated.groupBy { (parentOf[it.second.category] ?: it.second.category) }.mapValues { series(it.value) }
    }

    fun standing(limit: Long, rollover: Rollover, spent: Long, between: (LocalDate, LocalDate) -> Long) =
        BudgetStanding(limit, rollover.carryInto(cut, limit, schedule, between), spent)

    return BudgetProgress(
        period = period,
        cadence = config.period.cadence,
        spend = spend,
        cap = config.monthlyCapMinor?.let { standing(it, config.capRollover, spend.flow.spent, total::between) },
        categories = budgeted.associate { c ->
            val series = byName[c.name] ?: NO_SPEND
            c.id to standing(c.budgetMinor!!, c.rollover, spend.categories[c.name] ?: 0L, series::between)
        },
        groups = groupLimits.associate { (g, limit) ->
            val names = g.categoryIds.mapNotNull(namesById::get).toSet()
            g.id to standing(limit, g.rollover, names.sumOf { spend.categories[it] ?: 0L }) { s, n ->
                names.sumOf { (byName[it] ?: NO_SPEND).between(s, n) }
            }
        },
    )
}

/**
 * What to store for one budget after a save (docs/adr/0012-budget-carry-over-is-derived-and-frozen-on-change.md).
 * [inputsChanged] means its limit, the budget period, or for a group its member categories changed.
 */
fun Rollover.afterSave(
    newPolicy: RolloverPolicy,
    inputsChanged: Boolean,
    carryMinor: Long,
    newCurrentStart: LocalDate,
    startFresh: Boolean = false,
): Rollover =
    if (!inputsChanged && newPolicy == policy && !startFresh) this
    else frozen(if (startFresh) 0L else carryMinor, newPolicy, newCurrentStart)

fun budgetPeriodAdjective(cadence: BudgetCadence): String = when (cadence) {
    BudgetCadence.MONTHLY -> "Monthly"
    BudgetCadence.WEEKLY -> "Weekly"
    BudgetCadence.FORTNIGHTLY -> "Biweekly"
    BudgetCadence.PAY_SCHEDULE -> "Pay period"
}

fun thisBudgetPeriod(cadence: BudgetCadence): String = when (cadence) {
    BudgetCadence.MONTHLY -> "this month"
    BudgetCadence.WEEKLY -> "this week"
    BudgetCadence.FORTNIGHTLY -> "these two weeks"
    BudgetCadence.PAY_SCHEDULE -> "this pay period"
}
