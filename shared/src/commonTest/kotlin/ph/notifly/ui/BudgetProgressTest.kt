package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.domain.model.BudgetGroup
import ph.notifly.domain.model.BudgetPeriod
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.FinancialConfiguration
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.Rollover
import ph.notifly.domain.model.RolloverPolicy
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.WeekendRule

class BudgetProgressTest {
    private val zone = TimeZone.UTC

    private fun row(
        day: String, amountMinor: Long, category: String = "Food", type: TransactionType = TransactionType.EXPENSE,
        status: TransactionStatus = TransactionStatus.CONFIRMED, feeMinor: Long = 0,
    ) = Transaction(title = "[TEST] $category", amountMinor = amountMinor, type = type, status = status, category = category,
        feeMinor = feeMinor, occurredAt = LocalDate.parse(day).atTime(LocalTime(12, 0)).toInstant(zone), sourceApp = null,
        captureId = null, accountId = 1)

    private val food = Category(id = 1, name = "Food", type = TransactionType.EXPENSE, budgetMinor = 1_000)
    private val groceries = Category(id = 2, name = "Groceries", type = TransactionType.EXPENSE, parentId = 1)
    private val transport = Category(id = 3, name = "Transport", type = TransactionType.EXPENSE, budgetMinor = 2_000)

    @Test fun defaultMonthMatchesMonthInsights() {
        val today = LocalDate(2026, 9, 26)
        val rows = listOf(row("2026-09-03", 1_000), row("2026-08-20", 500), row("2026-09-10", 300, "Transport"),
            row("2026-09-01", 5_000, type = TransactionType.INCOME))
        val cats = listOf(food, transport)
        val progress = budgetProgress(rows, cats, emptyList(), FinancialConfiguration(monthlyCapMinor = 10_000), null, today, zone)
        val month = monthInsights(rows, today, zone)
        assertEquals(month.flow.spent, progress.cap!!.spentMinor)
        assertEquals(month.categories["Food"], progress.categories.getValue(1).spentMinor)
        assertEquals(month.categories["Transport"], progress.categories.getValue(3).spentMinor)
        assertEquals(LocalDate(2026, 9, 1), progress.period.start)
        assertEquals(LocalDate(2026, 10, 1), progress.period.next)
        assertEquals(0L, progress.cap!!.carryMinor)
    }

    @Test fun weeklyPeriodCountsOnlyCurrentWeekConfirmedAndTransferFee() {
        val config = FinancialConfiguration(monthlyCapMinor = 5_000,
            period = BudgetPeriod(BudgetCadence.WEEKLY, LocalDate(2026, 9, 21)))
        val rows = listOf(
            row("2026-09-20", 100), row("2026-09-21", 200), row("2026-09-22", 300),
            row("2026-09-22", 999, status = TransactionStatus.NEEDS_REVIEW),
            row("2026-09-23", 5_000, "Transfer", TransactionType.TRANSFER, feeMinor = 25),
        )
        val progress = budgetProgress(rows, emptyList(), emptyList(), config, null, LocalDate(2026, 9, 24), zone)
        assertEquals(LocalDate(2026, 9, 21), progress.period.start)
        assertEquals(LocalDate(2026, 9, 28), progress.period.next)
        assertEquals(525L, progress.cap!!.spentMinor)
    }

    @Test fun subCategoryCountsTowardParentAndGroup() {
        val group = BudgetGroup(id = 10, name = "Essentials", fixedLimitMinor = 9_000, categoryIds = setOf(1, 3))
        val rows = listOf(row("2026-09-02", 100), row("2026-09-03", 200, "Groceries"), row("2026-09-04", 50, "Transport"))
        val progress = budgetProgress(rows, listOf(food, groceries, transport), listOf(group), FinancialConfiguration(),
            null, LocalDate(2026, 9, 10), zone)
        assertEquals(300L, progress.categories.getValue(1).spentMinor)
        assertEquals(setOf(1L, 3L), progress.categories.keys)
        assertEquals(50L, progress.categories.getValue(3).spentMinor)
        assertEquals(350L, progress.groups.getValue(10).spentMinor)
        assertEquals(progress.categories.getValue(1).spentMinor + progress.categories.getValue(3).spentMinor,
            progress.groups.getValue(10).spentMinor)
    }

    @Test fun surplusCategoryCarryOverTwoCompletedMonths() {
        val rolling = food.copy(rollover = Rollover(RolloverPolicy.SURPLUS, LocalDate(2026, 7, 1)))
        val rows = listOf(row("2026-07-05", 300), row("2026-07-06", 100, "Groceries"), row("2026-08-10", 1_500),
            row("2026-09-02", 700), row("2026-06-15", 900))
        val progress = budgetProgress(rows, listOf(rolling, groceries), emptyList(), FinancialConfiguration(), null,
            LocalDate(2026, 9, 10), zone)
        // July: 0 + 1000 - 400 = 600; August: 600 + 1000 - 1500 = 100.
        val standing = progress.categories.getValue(1)
        assertEquals(100L, standing.carryMinor)
        assertEquals(1_100L, standing.effectiveMinor)
        assertEquals(700L, standing.spentMinor)
    }

    @Test fun bothCapCarryCanBeNegative() {
        val config = FinancialConfiguration(monthlyCapMinor = 1_000, capRollover = Rollover(RolloverPolicy.BOTH, LocalDate(2026, 7, 1)))
        val rows = listOf(row("2026-07-05", 1_500), row("2026-08-05", 1_800))
        val cap = budgetProgress(rows, emptyList(), emptyList(), config, null, LocalDate(2026, 9, 10), zone).cap!!
        // July: 1000 - 1500 = -500; August: -500 + 1000 - 1800 = -1300.
        assertEquals(-1_300L, cap.carryMinor)
        assertEquals(-300L, cap.effectiveMinor)
    }

    @Test fun resetBudgetHasNoCarry() {
        val rows = listOf(row("2026-07-05", 100), row("2026-08-05", 100))
        val progress = budgetProgress(rows, listOf(food), emptyList(), FinancialConfiguration(), null, LocalDate(2026, 9, 10), zone)
        assertEquals(0L, progress.categories.getValue(1).carryMinor)
    }

    @Test fun payPeriodStartsOnWeekendShiftedPayday() {
        val schedule = PaySchedule.MonthDays(listOf(15, 30), WeekendRule.FRIDAY_BEFORE)
        val config = FinancialConfiguration(period = BudgetPeriod(BudgetCadence.PAY_SCHEDULE))
        // Aug 15 2026 is a Saturday, Aug 30 a Sunday.
        val progress = budgetProgress(emptyList(), emptyList(), emptyList(), config, schedule, LocalDate(2026, 8, 20), zone)
        assertEquals(LocalDate(2026, 8, 14), progress.period.start)
        assertEquals(LocalDate(2026, 8, 28), progress.period.next)
        assertEquals(BudgetCadence.PAY_SCHEDULE, progress.cadence)
    }

    @Test fun afterSave() {
        val start = LocalDate(2026, 7, 1)
        val newStart = LocalDate(2026, 9, 1)
        val rollover = Rollover(RolloverPolicy.SURPLUS, start, 50)
        assertSame(rollover, rollover.afterSave(RolloverPolicy.SURPLUS, false, 700, newStart))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, newStart, 700), rollover.afterSave(RolloverPolicy.SURPLUS, true, 700, newStart))
        assertEquals(Rollover(RolloverPolicy.SURPLUS, newStart, 0), rollover.afterSave(RolloverPolicy.SURPLUS, false, 700, newStart, startFresh = true))
        assertEquals(Rollover(), rollover.afterSave(RolloverPolicy.RESET, true, 700, newStart))
    }

    @Test fun periodCopy() {
        assertEquals("Biweekly", budgetPeriodAdjective(BudgetCadence.FORTNIGHTLY))
        assertEquals("these two weeks", thisBudgetPeriod(BudgetCadence.FORTNIGHTLY))
    }
}
