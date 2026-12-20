package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun day(text: String) = LocalDate.parse(text)

private fun bill(startsOn: String, repeat: BillRepeat, statementDay: Int? = null, daysAfter: Int = 0, windowDays: Int = 0, settled: Int = 0) =
    Bill(id = 1, name = "[TEST] Water", amountMinor = 85_000, startsOn = day(startsOn), repeat = repeat, settled = settled,
        status = TransactionStatus.CONFIRMED, createdAt = Instant.fromEpochMilliseconds(0),
        statementDay = statementDay, daysAfterStatement = daysAfter, windowDays = windowDays)

private fun Bill.dates(count: Int) = (0 until count).map { occurrence(it).toString() }

class BillScheduleTest {
    @Test fun biweeklyCrossesLeapDay() {
        assertEquals(listOf("2028-02-15", "2028-02-29", "2028-03-14"), bill("2028-02-15", BillRepeat.BIWEEKLY).dates(3))
    }

    @Test fun lastBusinessDayMovesOffWeekends() {
        // Jan 31 and Feb 28 2026 are Saturdays; May 31 is a Sunday.
        assertEquals(listOf("2026-01-30", "2026-02-27", "2026-03-31", "2026-04-30", "2026-05-29"),
            bill("2026-01-01", BillRepeat.LAST_BUSINESS_DAY).dates(5))
    }

    @Test fun lastWeekdayTakesTheStartsWeekdayIncludingLeapFebruary() {
        // Feb 4 2028 is a Friday; Feb 29 2028 is a Tuesday, so the last Friday is the 25th.
        assertEquals(listOf("2028-02-25", "2028-03-31", "2028-04-28"), bill("2028-02-04", BillRepeat.LAST_WEEKDAY).dates(3))
    }

    @Test fun statementDayClampsToShortMonthsWithoutDrift() {
        val b = bill("2026-01-01", BillRepeat.STATEMENT, statementDay = 31, daysAfter = 21)
        assertEquals(listOf("2026-01-21", "2026-02-21", "2026-03-21", "2026-04-21"), b.dates(4))
        assertEquals(listOf("2028-03-21", "2028-04-19"), bill("2028-03-01", BillRepeat.STATEMENT, statementDay = 29, daysAfter = 21).dates(2))
        assertEquals("2027-03-21", bill("2027-03-01", BillRepeat.STATEMENT, statementDay = 30, daysAfter = 21).occurrence(0).toString())
    }

    @Test fun aSixtyDayStatementThreeMonthsBackIsTheFirstDueAndStaysFirstOnceSaved() {
        // Dec 31 2025 + 60 days is Mar 1 2026.
        val b = bill("2026-03-01", BillRepeat.STATEMENT, statementDay = 31, daysAfter = 60)
        assertEquals(listOf("2026-03-01", "2026-04-01", "2026-04-29"), b.dates(3))
        assertEquals(b.dates(3), b.copy(startsOn = b.occurrence(0)).dates(3))
    }

    @Test fun statementFromAnEarlierMonthCanBeTheFirstDue() {
        // The Feb 25 statement falls due on Mar 18, which is after a Mar 10 start.
        assertEquals(listOf("2026-03-18", "2026-04-15"), bill("2026-03-10", BillRepeat.STATEMENT, statementDay = 25, daysAfter = 21).dates(2))
    }

    @Test fun everyRuleStartsOnOrAfterItsAnchorAndNeverRepeatsOrOverlapsItsWindow() {
        val rules = BillRepeat.entries.filter { it != BillRepeat.ONCE }
        var start = day("2027-12-01")
        repeat(70) {
            rules.forEach { repeat ->
                val b = bill(start.toString(), repeat, statementDay = 31, daysAfter = 60, windowDays = maxWindowDays(repeat))
                b.validate()
                assertTrue(b.occurrence(0) >= b.startsOn, "$repeat from $start")
                // Saving stores the first due date as the anchor; that must not move the series.
                assertEquals(b.dates(12), b.copy(startsOn = b.occurrence(0)).dates(12), "$repeat from $start")
                (0 until 60).forEach { n ->
                    assertTrue(b.windowStart(b.occurrence(n + 1)) > b.occurrence(n), "$repeat from $start at $n")
                }
            }
            start = start.plus(11, DateTimeUnit.DAY)
        }
    }

    @Test fun validationRejectsOutOfRangeScheduleFields() {
        assertFailsWith<IllegalArgumentException> { bill("2026-01-01", BillRepeat.STATEMENT, statementDay = null, daysAfter = 21).validate() }
        assertFailsWith<IllegalArgumentException> { bill("2026-01-01", BillRepeat.STATEMENT, statementDay = 32, daysAfter = 21).validate() }
        assertFailsWith<IllegalArgumentException> { bill("2026-01-01", BillRepeat.STATEMENT, statementDay = 5, daysAfter = 0).validate() }
        assertFailsWith<IllegalArgumentException> { bill("2026-01-01", BillRepeat.WEEKLY, windowDays = 7).validate() }
        assertFailsWith<IllegalArgumentException> { bill("2026-01-01", BillRepeat.MONTHLY, windowDays = -1).validate() }
        bill("2026-01-01", BillRepeat.MONTHLY, windowDays = 9).validate()
    }

    @Test fun windowKeepsOneDueDateForOverdueAndTotals() {
        val b = bill("2026-03-10", BillRepeat.MONTHLY, windowDays = 9)
        assertEquals(day("2026-03-01"), b.windowStart(day("2026-03-10")))
        val up = upcoming(listOf(b), day("2026-03-05"))
        assertEquals(listOf(day("2026-03-10")), up.thisWeek.map { it.dueOn })
        assertEquals(1, upcoming(listOf(b), day("2026-03-11")).overdue.size)
    }

    @Test fun paymentSuggestionsCoverTheWholeWindow() {
        val b = bill("2026-03-25", BillRepeat.MONTHLY, windowDays = 20)
        val early = Transaction(id = 9, title = "[TEST] Water", amountMinor = 85_000, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "Bills", occurredAt = day("2026-03-02").atStartOfDayIn(TimeZone.UTC),
            sourceApp = null, captureId = null, accountId = 1)
        assertEquals(listOf(9L), paymentCandidates(b, day("2026-03-25"), listOf(early), emptyList(), TimeZone.UTC).map { it.id })
    }

    @Test fun rescheduleMustStartAfterRecordedHistory() {
        val before = bill("2026-01-05", BillRepeat.MONTHLY, settled = 2)
        val last = day("2026-02-05")
        assertFailsWith<IllegalArgumentException> { requireScheduleAfterHistory(before, bill("2026-02-05", BillRepeat.BIWEEKLY), last) }
        requireScheduleAfterHistory(before, bill("2026-02-06", BillRepeat.BIWEEKLY), last)
        // Amount or window edits keep the schedule, so history doesn't block them.
        requireScheduleAfterHistory(before, before.copy(amountMinor = 1, windowDays = 5), last)
        requireScheduleAfterHistory(before, bill("2026-01-01", BillRepeat.WEEKLY), null)
    }

    @Test fun rescheduledBillKeepsPaidHistoryWithoutProjectingItAgain() {
        val payments = listOf(
            BillPayment(1, 1, day("2026-01-05"), 11, Instant.fromEpochMilliseconds(0)),
            BillPayment(2, 1, day("2026-02-05"), 12, Instant.fromEpochMilliseconds(0)),
        )
        val after = bill("2026-03-10", BillRepeat.BIWEEKLY)
        val rows = billOccurrences(listOf(after), payments, day("2026-01-01"), day("2026-04-30"))
        assertEquals(listOf("2026-01-05", "2026-02-05", "2026-03-10", "2026-03-24", "2026-04-07", "2026-04-21"), rows.map { it.dueOn.toString() })
        assertEquals(listOf(true, true, false, false, false, false), rows.map { it.paid })
        assertTrue(upcoming(listOf(after), day("2026-03-01")).overdue.isEmpty())
    }
}
