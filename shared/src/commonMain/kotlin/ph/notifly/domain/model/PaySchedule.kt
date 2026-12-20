package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

enum class WeekendRule { FRIDAY_BEFORE, MONDAY_AFTER, AS_SCHEDULED }

sealed interface PaySchedule {
    val weekend: WeekendRule

    /** Payday exceptions: a scheduled date, before the weekend rule, to the date that payday actually arrives. */
    val exceptions: Map<LocalDate, LocalDate>

    /** Every [weeks] weeks (1 or 2) on [anchor]'s weekday, phased from [anchor]; a future anchor works too. */
    data class EveryWeeks(
        val anchor: LocalDate,
        val weeks: Int,
        override val weekend: WeekendRule,
        override val exceptions: Map<LocalDate, LocalDate> = emptyMap(),
    ) : PaySchedule {
        init { require(weeks == 1 || weeks == 2) { "Pay schedule runs every 1 or 2 weeks" } }
    }

    /** Days of month 1..31; a day past the month's length means its last day (30 → Feb 28/29, 31 = last day). */
    data class MonthDays(
        val days: List<Int>,
        override val weekend: WeekendRule,
        override val exceptions: Map<LocalDate, LocalDate> = emptyMap(),
    ) : PaySchedule {
        init { require(days.isNotEmpty() && days.all { it in 1..31 }) { "Pay days must be between 1 and 31" } }
    }
}

data class PayPeriod(val start: LocalDate, val next: LocalDate, val previousStart: LocalDate)

fun PaySchedule.withWeekend(rule: WeekendRule): PaySchedule = when (this) {
    is PaySchedule.EveryWeeks -> copy(weekend = rule)
    is PaySchedule.MonthDays -> copy(weekend = rule)
}

fun PaySchedule.withExceptions(value: Map<LocalDate, LocalDate>): PaySchedule = when (this) {
    is PaySchedule.EveryWeeks -> copy(exceptions = value)
    is PaySchedule.MonthDays -> copy(exceptions = value)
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

private fun PaySchedule.actual(scheduled: LocalDate): LocalDate = exceptions[scheduled] ?: scheduled.shifted(weekend)

/** Scheduled dates in [from]..[to] (widened by [margin] days) with the date each is actually paid, sorted by scheduled date. */
private fun PaySchedule.scheduledAround(from: LocalDate, to: LocalDate, margin: Int = 62): List<Pair<LocalDate, LocalDate>> =
    rawPaydays(from.minus(margin, DateTimeUnit.DAY), to.plus(margin, DateTimeUnit.DAY)).distinct().sorted().map { it to actual(it) }

/** Paydays in [from]..[to] inclusive as (scheduled date, actual date), sorted by actual date. */
fun PaySchedule.scheduledPaydays(from: LocalDate, to: LocalDate): List<Pair<LocalDate, LocalDate>> =
    scheduledAround(from, to).filter { it.second in from..to }.distinctBy { it.second }.sortedBy { it.second }

/** Paydays in [from]..[to] inclusive, with weekend shifts and payday exceptions applied, distinct and sorted. */
fun PaySchedule.paydays(from: LocalDate, to: LocalDate): List<LocalDate> = scheduledPaydays(from, to).map { it.second }

/**
 * Dates [scheduled]'s payday may move to: strictly between the paydays around it, so a payday exception never
 * reorders, merges or splits pay periods. Null when [scheduled] is not a scheduled date, shares its usual date with
 * another scheduled date (two weekend days moved to one Friday), or no other day fits.
 */
fun PaySchedule.exceptionRange(scheduled: LocalDate): ClosedRange<LocalDate>? {
    val around = scheduledAround(scheduled, scheduled)
    val index = around.indexOfFirst { it.first == scheduled }
    if (index <= 0 || index == around.lastIndex) return null
    val usual = usualPayday(scheduled)
    if (around[index - 1].second == usual || around[index + 1].second == usual) return null
    val first = around[index - 1].second.plus(1, DateTimeUnit.DAY)
    val last = around[index + 1].second.minus(1, DateTimeUnit.DAY)
    return if (first <= last) first..last else null
}

/** The date [scheduled]'s payday arrives without a payday exception: the weekend rule applied. */
fun PaySchedule.usualPayday(scheduled: LocalDate): LocalDate = scheduled.shifted(weekend)

/**
 * This schedule keeping only payday exceptions that still fit it; a stored or restored exception may not. Each is
 * checked in date order against the ones already kept, so a dropped exception never vouches for another.
 */
fun PaySchedule.withValidExceptions(): PaySchedule =
    exceptions.entries.sortedBy { it.key }.fold(withExceptions(emptyMap())) { kept, (scheduled, date) ->
        val next = kept.withExceptions(kept.exceptions + (scheduled to date))
        if (date != kept.usualPayday(scheduled) && next.exceptionRange(scheduled)?.contains(date) == true) next else kept
    }

/** The pay period [today] falls in: it starts on the last payday on or before [today]. */
fun PaySchedule.periodOn(today: LocalDate): PayPeriod {
    val dates = paydays(today.minus(93, DateTimeUnit.DAY), today.plus(93, DateTimeUnit.DAY))
    val start = checkNotNull(dates.lastOrNull { it <= today }) { "No payday near $today" }
    val next = checkNotNull(dates.firstOrNull { it > today }) { "No payday after $today" }
    val previousStart = checkNotNull(dates.lastOrNull { it < start }) { "No payday before $start" }
    return PayPeriod(start, next, previousStart)
}
