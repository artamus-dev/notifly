package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType

class InsightsTest {
    private val zone = TimeZone.UTC
    private val today = LocalDate(2026, 9, 26)

    private fun row(
        day: String, amountMinor: Long, type: TransactionType = TransactionType.EXPENSE,
        category: String = "Food", status: TransactionStatus = TransactionStatus.CONFIRMED,
    ) = Transaction(title = "[TEST] $category", amountMinor = amountMinor, type = type, status = status, category = category,
        occurredAt = LocalDate.parse(day).atTime(LocalTime(12, 0)).toInstant(zone), sourceApp = null, captureId = null, accountId = 1)

    private val rows = listOf(
        row("2026-09-26", 10_000),
        row("2026-09-20", 5_000, category = "Transport"),
        row("2026-09-19", 99_999),                                       // one day before the 7-day window
        row("2026-09-15", 20_000),
        row("2026-09-25", 300_000, TransactionType.INCOME, "Income"),
        row("2026-09-24", 50_000, TransactionType.TRANSFER, "Transfer"),
        row("2026-09-24", 70_000, status = TransactionStatus.NEEDS_REVIEW),
        row("2026-09-27", 1_000),                                        // future-dated
    )

    @Test fun chartSlicesFoldEverythingPastTheLimitIntoOneSlice() {
        val shares = listOf("Food" to 500L, "Bills" to 300L, "Other" to 100L, "Gifts" to 60L, "Fees" to 40L)
        assertEquals(shares.take(2) + ("3 more" to 200L), chartSlices(shares, 2))
        assertEquals(shares, chartSlices(shares, 5))
    }

    @Test fun transferFeesGetTheirOwnShareSoCategoriesSumToSpent() {
        val fee = row("2026-09-24", 50_000, TransactionType.TRANSFER, "Transfer").copy(feeMinor = 1_500)
        val w = windowInsights(rows + fee, today, 7, zone)
        assertEquals(CategorySpend(TRANSFER_FEES, 1_500, 0), w.categories.single { it.category == TRANSFER_FEES })
        assertEquals(w.current.spent, w.categories.sumOf { it.spent })
        val named = windowInsights(rows + fee + row("2026-09-25", 2_000, category = TRANSFER_FEES), today, 7, zone)
        assertEquals(CategorySpend(TRANSFER_FEES, 3_500, 0), named.categories.single { it.category == TRANSFER_FEES })
        val earlierFee = fee.copy(occurredAt = row("2026-09-16", 0).occurredAt)
        val compared = windowInsights(rows + earlierFee + row("2026-09-25", 2_000, category = TRANSFER_FEES), today, 7, zone)
        assertEquals(CategorySpend(TRANSFER_FEES, 2_000, 1_500), compared.categories.single { it.category == TRANSFER_FEES })
    }

    @Test fun windowCountsConfirmedCashFlowAndComparesToPreviousWindow() {
        val w = windowInsights(rows, today, 7, zone)
        assertEquals(LocalDate(2026, 9, 20), w.start)
        assertEquals(CashFlow(income = 300_000, spent = 15_000), w.current)
        assertEquals(CashFlow(spent = 119_999), w.previous)
        assertEquals(listOf(5_000L, 0, 0, 0, 0, 0, 10_000), w.daily)
        assertEquals(listOf(CategorySpend("Food", 10_000, 119_999), CategorySpend("Transport", 5_000, 0)), w.categories)
        assertEquals(listOf(10_000L, 5_000), w.largest.map { it.amountMinor })
        assertEquals(2_142L, w.dailyAverage)
    }

    @Test fun windowTracksIncomePerDayCategoryAndLargest() {
        val extra = listOf(
            row("2026-09-22", 100_000, TransactionType.INCOME, "Gift"),
            row("2026-09-22", 40_000, TransactionType.INCOME, "Gift"),
            row("2026-09-15", 200_000, TransactionType.INCOME, "Income"),
            row("2026-09-21", 9_000, TransactionType.INCOME, "Income", TransactionStatus.NEEDS_REVIEW),
        )
        val w = windowInsights(rows + extra, today, 7, zone)
        assertEquals(listOf(0L, 0, 140_000, 0, 0, 300_000, 0), w.dailyIncome)
        assertEquals(listOf(CategorySpend("Income", 300_000, 200_000), CategorySpend("Gift", 140_000, 0)), w.incomeCategories)
        assertEquals(listOf(300_000L, 100_000, 40_000), w.largestIncome.map { it.amountMinor })
        assertEquals(440_000L / 7, w.dailyIncomeAverage)
        val none = windowInsights(emptyList(), today, 7, zone)
        assertEquals(List(7) { 0L }, none.dailyIncome)
        assertEquals(emptyList(), none.incomeCategories)
        assertEquals(0L, none.dailyIncomeAverage)
    }

    @Test fun monthProjectsSpendingAndSplitsRemainingBudget() {
        val m = monthInsights(rows, today, zone)
        assertEquals(CashFlow(income = 300_000, spent = 134_999), m.flow)
        assertEquals(mapOf("Food" to 129_999L, "Transport" to 5_000L), m.categories)
        assertEquals(30, m.length)
        assertEquals(5, m.daysLeft)
        assertEquals(134_999L * 30 / 26, m.projected)
        assertEquals((200_000L - 134_999) / 5, m.perDayLeft(200_000))
        assertEquals(0L, m.perDayLeft(100_000))
        assertEquals(29, monthInsights(emptyList(), LocalDate(2028, 2, 1), zone).length)
    }

    @Test fun customRangeComparesAgainstSameLengthSpanBeforeIt() {
        val insights = rangeInsights(rows, LocalDate(2026, 9, 15), LocalDate(2026, 9, 26), zone)
        assertEquals(12, insights.days)
        assertEquals(LocalDate(2026, 9, 26), insights.end)
        // Previous window is the 12 days before 2026-09-15: only 2026-09-03..14 counts, which has no rows here.
        assertEquals(CashFlow(), insights.previous)
    }

    @Test fun payPeriodComparesFromPreviousPaydayCappedBeforeStart() {
        val insights = rangeInsights(rows, LocalDate(2026, 9, 21), LocalDate(2026, 9, 26), zone,
            previousStart = LocalDate(2026, 9, 7))
        assertEquals(6, insights.days)
        assertEquals(CashFlow(), insights.previous)
        // A 6-day comparison from 09-15 runs to 09-20 (capped before 09-21): 20_000 + 99_999 + 5_000.
        val sameSpan = rangeInsights(rows, LocalDate(2026, 9, 21), LocalDate(2026, 9, 26), zone, previousStart = LocalDate(2026, 9, 15))
        assertEquals(124_999L, sameSpan.previous.spent)
    }

    @Test fun barBucketsSizeAndSums() {
        val values = List(365) { 1L }
        val daily = barBuckets(List(30) { 1L }, LocalDate(2026, 9, 1))
        assertEquals(30, daily.size)
        val weekly = barBuckets(List(90) { 2L }, LocalDate(2026, 7, 1))
        assertEquals(13, weekly.size)
        assertEquals(180L, weekly.sumOf { it.amount })
        val monthly = barBuckets(values, LocalDate(2026, 1, 1))
        assertEquals(12, monthly.size)
        assertEquals(365L, monthly.sumOf { it.amount })
        assertEquals(LocalDate(2026, 2, 1), monthly[1].from)
        assertEquals(LocalDate(2026, 2, 28), monthly[1].to)
    }

    @Test fun yearInsightsCountsOnlyConfirmedNonDisbursedRows() {
        val year = listOf(
            row("2026-03-02", 40_000, category = "Bills"),
            row("2026-03-05", 90_000, status = TransactionStatus.NEEDS_REVIEW),
            row("2026-03-09", 30_000, category = "Food"),
            row("2026-03-10", 200_000, TransactionType.INCOME, "Income"),
        )
        val insights = yearInsights(year, 2026, LocalDate(2026, 9, 26), zone)
        assertEquals(3, insights.confirmed)
        assertEquals(CashFlow(income = 200_000L, spent = 70_000L), insights.flow)
        assertEquals("Bills", insights.categories.first().category)
        assertEquals(70_000L, insights.monthlySpend[2])
        assertEquals(null, insights.monthlySpend[9])
        assertEquals(40_000L, insights.largest?.amountMinor)
        // Elapsed 2026-01-01..09-26 is 269 days; spending fell on two of them.
        assertEquals(269, insights.elapsedDays)
        assertEquals(267, insights.noSpendDays)
    }

    @Test fun yearInsightsCurrentYearStopsAtToday() {
        val insights = yearInsights(rows, 2026, today, zone)
        assertEquals(true, insights.toDate)
        assertEquals(6, insights.confirmed)
        assertEquals(null, insights.monthlySpend[9])
        assertEquals(listOf(2026), insightYears(rows, zone))
    }

    @Test fun percentChangeNeedsABaseline() {
        assertNull(percentChange(500, 0))
        assertEquals(-50L, percentChange(50, 100))
        assertEquals(25L, percentChange(125, 100))
    }
}
