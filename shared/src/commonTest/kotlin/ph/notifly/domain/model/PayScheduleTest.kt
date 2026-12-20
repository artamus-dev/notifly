package ph.notifly.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate

class PayScheduleTest {
    private fun d(text: String) = LocalDate.parse(text)

    private val biweeklyMonday = PaySchedule.EveryWeeks(d("2026-10-05"), 2, WeekendRule.FRIDAY_BEFORE)

    @Test fun biweeklyMondayFromPastAnchor() {
        assertEquals(listOf("2026-10-05", "2026-10-19", "2026-11-02").map(::d),
            biweeklyMonday.paydays(d("2026-10-01"), d("2026-11-05")))
    }

    @Test fun biweeklyMondayFromFutureAnchorKeepsPhase() {
        val future = PaySchedule.EveryWeeks(d("2026-12-07"), 2, WeekendRule.AS_SCHEDULED)
        assertEquals(listOf("2026-10-12", "2026-10-26").map(::d), future.paydays(d("2026-10-01"), d("2026-10-31")))
    }

    @Test fun monthDaysClampToShorterMonths() {
        val schedule = PaySchedule.MonthDays(listOf(15, 31), WeekendRule.AS_SCHEDULED)
        assertEquals(listOf("2027-02-15", "2027-02-28").map(::d), schedule.paydays(d("2027-02-01"), d("2027-02-28")))
        assertEquals(listOf("2026-04-15", "2026-04-30").map(::d), schedule.paydays(d("2026-04-01"), d("2026-04-30")))
    }

    @Test fun fridayBeforeMovesSundayFirstAcrossMonthBoundary() {
        val schedule = PaySchedule.MonthDays(listOf(1), WeekendRule.FRIDAY_BEFORE)
        assertEquals(listOf("2026-10-01", "2026-10-30").map(::d), schedule.paydays(d("2026-10-01"), d("2026-10-31")))
        assertEquals(emptyList(), schedule.paydays(d("2026-11-01"), d("2026-11-30")))
    }

    @Test fun mondayAfterMovesWeekendPaydaysForward() {
        val schedule = PaySchedule.MonthDays(listOf(15), WeekendRule.MONDAY_AFTER)
        assertEquals(listOf(d("2026-08-17")), schedule.paydays(d("2026-08-01"), d("2026-08-31")))
        assertEquals(listOf(d("2026-11-16")), schedule.paydays(d("2026-11-01"), d("2026-11-30")))
    }

    @Test fun asScheduledKeepsWeekendDates() {
        val schedule = PaySchedule.MonthDays(listOf(15), WeekendRule.AS_SCHEDULED)
        assertEquals(listOf(d("2026-11-15")), schedule.paydays(d("2026-11-01"), d("2026-11-30")))
    }

    @Test fun periodOnPaydayStartsNewPeriod() {
        assertEquals(PayPeriod(d("2026-10-05"), d("2026-10-19"), d("2026-09-21")), biweeklyMonday.periodOn(d("2026-10-05")))
    }

    @Test fun periodOnDayBeforePaydayStaysInPreviousPeriod() {
        assertEquals(PayPeriod(d("2026-09-21"), d("2026-10-05"), d("2026-09-07")), biweeklyMonday.periodOn(d("2026-10-04")))
    }

    // Synthetic: paid on the 10th and 25th; Christmas 2026 is a Friday and pay arrives on the 24th instead.
    private val holidayMove = PaySchedule.MonthDays(listOf(10, 25), WeekendRule.FRIDAY_BEFORE, mapOf(d("2026-12-25") to d("2026-12-24")))

    @Test fun paydayExceptionMovesOnePaydayAndItsPeriods() {
        assertEquals(listOf("2026-12-10", "2026-12-24").map(::d), holidayMove.paydays(d("2026-12-01"), d("2026-12-31")))
        assertEquals(listOf(d("2026-11-25")), holidayMove.paydays(d("2026-11-11"), d("2026-11-30")))
        assertEquals(PayPeriod(d("2026-12-10"), d("2026-12-24"), d("2026-11-25")), holidayMove.periodOn(d("2026-12-23")))
        assertEquals(PayPeriod(d("2026-12-24"), d("2027-01-08"), d("2026-12-10")), holidayMove.periodOn(d("2026-12-24")))
        assertEquals(listOf(d("2026-12-10") to d("2026-12-10"), d("2026-12-25") to d("2026-12-24")),
            holidayMove.scheduledPaydays(d("2026-12-01"), d("2026-12-31")))
    }

    @Test fun paydayExceptionTakesThePlaceOfTheWeekendRule() {
        // Sunday 10 January 2027 would move to Friday the 8th; this employer pays on Monday the 11th instead.
        val schedule = holidayMove.withExceptions(mapOf(d("2027-01-10") to d("2027-01-11")))
        assertEquals(d("2027-01-08"), schedule.usualPayday(d("2027-01-10")))
        assertEquals(listOf("2027-01-11", "2027-01-25").map(::d), schedule.paydays(d("2027-01-01"), d("2027-01-31")))
    }

    @Test fun paydayExceptionStaysBetweenTheNeighboringPaydays() {
        assertEquals(d("2026-12-11")..d("2027-01-07"), holidayMove.exceptionRange(d("2026-12-25")))
        assertNull(holidayMove.exceptionRange(d("2026-12-26")))
    }

    @Test fun paydayExceptionsThatNoLongerFitAreDropped() {
        val stored = holidayMove.withExceptions(mapOf(
            d("2026-12-25") to d("2026-12-24"),
            d("2026-11-25") to d("2026-11-25"),
            d("2026-11-26") to d("2026-11-24"),
            d("2026-11-10") to d("2026-11-26"),
        ))
        assertEquals(mapOf(d("2026-12-25") to d("2026-12-24")), stored.withValidExceptions().exceptions)
        val newDays = (holidayMove as PaySchedule.MonthDays).copy(days = listOf(15, 31))
        assertEquals(emptyMap(), newDays.withValidExceptions().exceptions)
    }

    @Test fun droppedPaydayExceptionNeverVouchesForAnother() {
        // Nov 10 cannot move onto Oct 25's payday, so Nov 25 moving to Nov 9 would put it before Nov 10.
        val stored = PaySchedule.MonthDays(listOf(10, 25), WeekendRule.AS_SCHEDULED,
            mapOf(d("2026-11-10") to d("2026-10-25"), d("2026-11-25") to d("2026-11-09")))
        assertEquals(emptyMap(), stored.withValidExceptions().exceptions)
    }

    @Test fun weekendMergedPaydayCannotBeSplit() {
        // Saturday 14 and Sunday 15 November 2026 are both paid on Friday the 13th: one payday, not two.
        val schedule = PaySchedule.MonthDays(listOf(14, 15), WeekendRule.FRIDAY_BEFORE)
        assertNull(schedule.exceptionRange(d("2026-11-14")))
        assertNull(schedule.exceptionRange(d("2026-11-15")))
        assertEquals(emptyMap(), schedule.withExceptions(mapOf(d("2026-11-15") to d("2026-11-16"))).withValidExceptions().exceptions)
    }
}
