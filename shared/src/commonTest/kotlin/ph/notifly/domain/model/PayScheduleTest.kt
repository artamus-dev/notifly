package ph.notifly.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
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
}
