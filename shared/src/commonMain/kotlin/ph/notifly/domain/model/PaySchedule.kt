package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

enum class WeekendRule { FRIDAY_BEFORE, MONDAY_AFTER, AS_SCHEDULED }

sealed interface PaySchedule {
    val weekend: WeekendRule

    /** Every [weeks] weeks (1 or 2) on [anchor]'s weekday, phased from [anchor]; a future anchor works too. */
    data class EveryWeeks(val anchor: LocalDate, val weeks: Int, override val weekend: WeekendRule) : PaySchedule {
        init { require(weeks == 1 || weeks == 2) { "Pay schedule runs every 1 or 2 weeks" } }
    }

    /** Days of month 1..31; a day past the month's length means its last day (30 → Feb 28/29, 31 = last day). */
    data class MonthDays(val days: List<Int>, override val weekend: WeekendRule) : PaySchedule {
        init { require(days.isNotEmpty() && days.all { it in 1..31 }) { "Pay days must be between 1 and 31" } }
    }
}

data class PayPeriod(val start: LocalDate, val next: LocalDate, val previousStart: LocalDate)

fun PaySchedule.withWeekend(rule: WeekendRule): PaySchedule = when (this) {
    is PaySchedule.EveryWeeks -> copy(weekend = rule)
    is PaySchedule.MonthDays -> copy(weekend = rule)
}

private fun LocalDate.shifted(rule: WeekendRule): LocalDate = when (dayOfWeek) {
    DayOfWeek.SATURDAY -> when (rule) {
        WeekendRule.FRIDAY_BEFORE -> minus(1, DateTimeUnit.DAY)
        WeekendRule.MONDAY_AFTER -> plus(2, DateTimeUnit.DAY)
        WeekendRule.AS_SCHEDULED -> this
    }
    DayOfWeek.SUNDAY -> when (rule) {
        WeekendRule.FRIDAY_BEFORE -> minus(2, DateTimeUnit.DAY)
        WeekendRule.MONDAY_AFTER -> plus(1, DateTimeUnit.DAY)
        WeekendRule.AS_SCHEDULED -> this
    }
    else -> this
}

private fun PaySchedule.rawPaydays(lo: LocalDate, hi: LocalDate): List<LocalDate> = when (this) {
    is PaySchedule.EveryWeeks -> {
        val step = 7 * weeks
        val offset = (anchor.toEpochDays() - lo.toEpochDays()).mod(step)
        generateSequence(lo.plus(offset, DateTimeUnit.DAY)) { it.plus(step, DateTimeUnit.DAY) }
            .takeWhile { it <= hi }
            .toList()
    }
    is PaySchedule.MonthDays -> {
        val out = mutableListOf<LocalDate>()
        var month = LocalDate(lo.year, lo.month, 1)
        while (month <= hi) {
            val length = month.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY).day
            days.forEach { out += LocalDate(month.year, month.month, minOf(it, length)) }
            month = month.plus(1, DateTimeUnit.MONTH)
        }
        out
    }
}

/** Paydays in [from]..[to] inclusive, with weekend shifts applied, distinct and sorted. */
fun PaySchedule.paydays(from: LocalDate, to: LocalDate): List<LocalDate> {
    val lo = from.minus(31, DateTimeUnit.DAY)
    val hi = to.plus(31, DateTimeUnit.DAY)
    return rawPaydays(lo, hi).map { it.shifted(weekend) }.filter { it in from..to }.distinct().sorted()
}

/** The pay period [today] falls in: it starts on the last payday on or before [today]. */
fun PaySchedule.periodOn(today: LocalDate): PayPeriod {
    val dates = paydays(today.minus(93, DateTimeUnit.DAY), today.plus(93, DateTimeUnit.DAY))
    val start = checkNotNull(dates.lastOrNull { it <= today }) { "No payday near $today" }
    val next = checkNotNull(dates.firstOrNull { it > today }) { "No payday after $today" }
    val previousStart = checkNotNull(dates.lastOrNull { it < start }) { "No payday before $start" }
    return PayPeriod(start, next, previousStart)
}
