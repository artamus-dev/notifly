package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

enum class BudgetCadence { WEEKLY, FORTNIGHTLY, MONTHLY, PAY_SCHEDULE }

/** Reuses pay-period math: a budget resets the way a payday recurs. [anchor] is the first day of any period. */
fun budgetSchedule(cadence: BudgetCadence, anchor: LocalDate, paySchedule: PaySchedule?): PaySchedule = when (cadence) {
    BudgetCadence.WEEKLY -> PaySchedule.EveryWeeks(anchor, 1, WeekendRule.AS_SCHEDULED)
    BudgetCadence.FORTNIGHTLY -> PaySchedule.EveryWeeks(anchor, 2, WeekendRule.AS_SCHEDULED)
    BudgetCadence.MONTHLY -> PaySchedule.MonthDays(listOf(anchor.day), WeekendRule.AS_SCHEDULED)
    BudgetCadence.PAY_SCHEDULE -> paySchedule ?: PaySchedule.MonthDays(listOf(1), WeekendRule.AS_SCHEDULED)
}

/**
 * One period setting for every budget. [anchor] is the first day of any period (weekday and phase for
 * WEEKLY/FORTNIGHTLY, day of month for MONTHLY) and is ignored for PAY_SCHEDULE. The default is the calendar month.
 */
data class BudgetPeriod(
    val cadence: BudgetCadence = BudgetCadence.MONTHLY,
    val anchor: LocalDate = LocalDate(2024, 1, 1),
) {
    fun schedule(paySchedule: PaySchedule?): PaySchedule = budgetSchedule(cadence, anchor, paySchedule)
}

enum class RolloverPolicy { RESET, SURPLUS, BOTH }

fun RolloverPolicy.normalize(carryMinor: Long): Long = when (this) {
    RolloverPolicy.RESET -> 0L
    RolloverPolicy.SURPLUS -> maxOf(0L, carryMinor)
    RolloverPolicy.BOTH -> carryMinor
}

/**
 * Carry-over is derived from the completed periods from [start] (a period's first day) on, beginning at
 * [startCarryMinor]; only these are stored (see docs/adr/0012-budget-carry-over-is-derived-and-frozen-on-change.md).
 */
data class Rollover(
    val policy: RolloverPolicy = RolloverPolicy.RESET,
    val start: LocalDate? = null,
    val startCarryMinor: Long = 0,
)

fun Rollover.carryInto(
    currentStart: LocalDate,
    limitMinor: Long,
    schedule: PaySchedule,
    spentMinor: (start: LocalDate, nextExclusive: LocalDate) -> Long,
): Long {
    if (policy == RolloverPolicy.RESET || start == null) return 0L
    var carry = policy.normalize(startCarryMinor)
    if (start >= currentStart) return carry
    schedule.paydays(start, currentStart).zipWithNext().forEach { (s, next) ->
        carry = policy.normalize(satSub(satAdd(carry, limitMinor), spentMinor(s, next)))
    }
    return carry
}

/**
 * What to store when a limit, policy or the budget period changes. [carryMinor] is [carryInto] computed under
 * the old inputs; pass 0 to start fresh or when turning a policy on.
 */
fun Rollover.frozen(carryMinor: Long, policy: RolloverPolicy, currentStart: LocalDate): Rollover =
    if (policy == RolloverPolicy.RESET) Rollover() else Rollover(policy, currentStart, policy.normalize(carryMinor))

/** Four years smooth out 52/53-week years and leap days. */
fun PaySchedule.periodsInFourYears(from: LocalDate): Int =
    paydays(from, from.plus(1460, DateTimeUnit.DAY)).size.coerceAtLeast(1)

/** The same yearly amount spread over a different period count, rounded half up, at least 1 for a positive limit. */
fun convertLimit(limitMinor: Long, fromPeriods: Int, toPeriods: Int): Long {
    require(limitMinor >= 0 && fromPeriods > 0 && toPeriods > 0) { "Limit and period counts must be positive" }
    val to = toPeriods.toLong()
    val from = fromPeriods.toLong()
    val q = limitMinor / to
    val r = limitMinor % to
    val converted = q * from + (r * from + to / 2) / to
    return if (limitMinor > 0) maxOf(1L, converted) else converted
}

private fun satAdd(a: Long, b: Long): Long {
    val sum = a + b
    return if (((a xor sum) and (b xor sum)) < 0) (if (a < 0) Long.MIN_VALUE else Long.MAX_VALUE) else sum
}

private fun satSub(a: Long, b: Long): Long {
    val diff = a - b
    return if (((a xor b) and (a xor diff)) < 0) (if (a < 0) Long.MIN_VALUE else Long.MAX_VALUE) else diff
}
