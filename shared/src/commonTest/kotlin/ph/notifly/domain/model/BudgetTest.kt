package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private fun d(text: String) = LocalDate.parse(text)

class BudgetTest {
    private val monthly = budgetSchedule(BudgetCadence.MONTHLY, d("2026-01-01"), null)

    private fun spender(daily: Map<LocalDate, Long>): (LocalDate, LocalDate) -> Long = { s, next ->
        daily.filterKeys { it >= s && it < next }.values.sum()
    }

    private val janFebMar = mapOf(d("2026-01-10") to 600L, d("2026-02-10") to 1300L)

    @Test
    fun resetAndNullStartAreZero() {
        val spent = spender(janFebMar)
        assertEquals(0L, Rollover(RolloverPolicy.RESET, d("2026-01-01"), 500).carryInto(d("2026-04-01"), 1000, monthly, spent))
        assertEquals(0L, Rollover(RolloverPolicy.BOTH, null, 500).carryInto(d("2026-04-01"), 1000, monthly, spent))
    }

    @Test
    fun surplusClampsAtZeroEachPeriod() {
        val carry = Rollover(RolloverPolicy.SURPLUS, d("2026-01-01"))
            .carryInto(d("2026-04-01"), 1000, monthly, spender(janFebMar))
        assertEquals(1100L, carry)
    }

    @Test
    fun bothCarriesOverspend() {
        val spent = spender(mapOf(d("2026-01-10") to 600L, d("2026-02-10") to 1700L))
        assertEquals(700L, Rollover(RolloverPolicy.BOTH, d("2026-01-01")).carryInto(d("2026-04-01"), 1000, monthly, spent))
        assertEquals(-300L, Rollover(RolloverPolicy.BOTH, d("2026-01-01")).carryInto(d("2026-03-01"), 1000, monthly, spent))
        val heavy = spender(mapOf(d("2026-03-05") to 2500L))
        assertEquals(-1500L, Rollover(RolloverPolicy.BOTH, d("2026-03-01")).carryInto(d("2026-04-01"), 1000, monthly, heavy))
    }

    @Test
    fun startAtOrAfterCurrentReturnsNormalizedStartCarry() {
        val spent = spender(emptyMap())
        assertEquals(0L, Rollover(RolloverPolicy.SURPLUS, d("2026-04-01"), -50).carryInto(d("2026-04-01"), 1000, monthly, spent))
        assertEquals(-50L, Rollover(RolloverPolicy.BOTH, d("2026-04-01"), -50).carryInto(d("2026-04-01"), 1000, monthly, spent))
    }

    @Test
    fun saturatesInsteadOfOverflowing() {
        val spent = spender(mapOf(d("2026-01-10") to Long.MAX_VALUE))
        val carry = Rollover(RolloverPolicy.BOTH, d("2026-01-01"), Long.MIN_VALUE)
            .carryInto(d("2026-02-01"), 1000, monthly, spent)
        assertEquals(Long.MIN_VALUE, carry)
    }

    @Test
    fun frozenStoresPolicyStartAndNormalizedCarry() {
        assertEquals(Rollover(), Rollover(RolloverPolicy.BOTH, d("2026-01-01"), 5).frozen(700, RolloverPolicy.RESET, d("2026-04-01")))
        assertEquals(
            Rollover(RolloverPolicy.SURPLUS, d("2026-04-01"), 0),
            Rollover().frozen(-300, RolloverPolicy.SURPLUS, d("2026-04-01")),
        )
        assertEquals(
            Rollover(RolloverPolicy.BOTH, d("2026-04-01"), -300),
            Rollover().frozen(-300, RolloverPolicy.BOTH, d("2026-04-01")),
        )
    }

    @Test
    fun payPeriodBoundariesUseWeekendShiftedPaydays() {
        val schedule = PaySchedule.MonthDays(listOf(15, 30), WeekendRule.FRIDAY_BEFORE)
        val currentStart = schedule.periodOn(d("2026-08-28")).start
        assertEquals(d("2026-08-28"), currentStart)
        val seen = mutableListOf<Pair<LocalDate, LocalDate>>()
        Rollover(RolloverPolicy.BOTH, d("2026-07-15")).carryInto(currentStart, 1000, schedule) { s, next ->
            seen += s to next
            0L
        }
        assertEquals(
            listOf(
                d("2026-07-15") to d("2026-07-30"),
                d("2026-07-30") to d("2026-08-14"),
                d("2026-08-14") to d("2026-08-28"),
            ),
            seen,
        )
    }

    @Test
    fun periodsInFourYears() {
        val from = d("2026-01-01")
        assertEquals(48, monthly.periodsInFourYears())
        assertTrue(budgetSchedule(BudgetCadence.FORTNIGHTLY, from, null).periodsInFourYears() == 104)
        assertTrue(budgetSchedule(BudgetCadence.WEEKLY, from, null).periodsInFourYears() == 208)
    }

    @Test
    fun convertLimitRoundsHalfUpAndKeepsPositive() {
        assertEquals(275_598L, convertLimit(1_200_000, 48, 209))
        assertTrue(kotlin.math.abs(convertLimit(275_598, 209, 48) - 1_200_000) <= 1)
        assertEquals(1L, convertLimit(1, 48, 209))
        assertEquals(12_345L, convertLimit(12_345, 48, 48))
        assertEquals(0L, convertLimit(0, 48, 209))
    }

    @Test
    fun convertLimitRefusesOverflowAndCountsIgnorePhase() {
        assertFailsWith<IllegalArgumentException> { convertLimit(Long.MAX_VALUE, 209, 48) }
        assertEquals(budgetSchedule(BudgetCadence.WEEKLY, d("2026-01-05"), null).periodsInFourYears(),
            budgetSchedule(BudgetCadence.WEEKLY, d("2026-01-08"), null).periodsInFourYears())
    }

    @Test
    fun checkpointAfterTheCutoffCarriesNothing() {
        val r = Rollover(RolloverPolicy.SURPLUS, d("2026-09-21"), 3_000)
        assertEquals(0L, r.carryInto(d("2026-09-01"), 1_000, budgetSchedule(BudgetCadence.MONTHLY, d("2026-01-01"), null)) { _, _ -> 0L })
    }

    @Test
    fun conversionGuardUsesTheRoundedRemainderAndPaydaysCountOnce() {
        assertFailsWith<IllegalArgumentException> { convertLimit(2_128_470_470_043_409_823, 208, 48) }
        assertEquals(Long.MAX_VALUE, convertLimit(Long.MAX_VALUE, 48, 48))
        assertTrue(PaySchedule.MonthDays(listOf(30, 31), WeekendRule.AS_SCHEDULED).periodsInFourYears() < 96)
    }
}
