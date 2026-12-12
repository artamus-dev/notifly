package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecurringDetectionTest {
    private val zone = TimeZone.UTC
    private val today = LocalDate(2026, 5, 10)
    private var nextId = 1L

    private fun spend(title: String, on: LocalDate, minor: Long, type: TransactionType = TransactionType.EXPENSE,
                      status: TransactionStatus = TransactionStatus.CONFIRMED) =
        Transaction(id = nextId++, title = title, amountMinor = minor, type = type, status = status, category = "Subscriptions",
            occurredAt = on.atStartOfDayIn(zone), sourceApp = null, captureId = null, accountId = 1)

    private fun monthly(title: String, vararg minors: Long, from: LocalDate = LocalDate(2026, 2, 5)) =
        minors.mapIndexed { i, m -> spend(title, LocalDate(from.year, from.month.number + i, from.day), m) }

    private fun detect(rows: List<Transaction>, refunds: List<PurchaseRefund> = emptyList(), shares: List<PurchaseShare> = emptyList(),
                       bills: List<Bill> = emptyList(), dismissed: Set<String> = emptySet()) =
        recurringSuggestions(rows, refunds, shares, bills, dismissed, today, zone)

    @Test fun threeSteadyMonthlyChargesSuggestAScheduleWithDatePreview() {
        val found = detect(monthly("Netflix", 54900, 54900, 54900)).single()
        assertEquals(BillRepeat.MONTHLY, found.repeat)
        assertEquals(54900L, found.amountMinor)
        assertEquals(listOf(LocalDate(2026, 6, 5), LocalDate(2026, 7, 5), LocalDate(2026, 8, 5)), found.nextDates)
        assertTrue(!found.amountVaries && !found.datesVary)
    }

    @Test fun twoMonthlyChargesAreNotEnough() {
        assertTrue(detect(monthly("Netflix", 54900, 54900)).isEmpty())
    }

    @Test fun twoYearlyChargesAreEnough() {
        val rows = listOf(spend("Domain", LocalDate(2024, 6, 1), 120000), spend("Domain", LocalDate(2025, 6, 2), 120000))
        assertEquals(BillRepeat.YEARLY, detect(rows).single().repeat)
    }

    @Test fun varyingAmountAndDatesAreFlaggedNotHidden() {
        val rows = listOf(spend("Meralco", LocalDate(2026, 2, 5), 100000), spend("Meralco", LocalDate(2026, 3, 7), 110000), spend("Meralco", LocalDate(2026, 4, 4), 120000))
        val found = detect(rows).single()
        assertTrue(found.amountVaries && found.datesVary)
        assertEquals(100000L to 120000L, found.lowMinor to found.highMinor)
        assertEquals(120000L, found.amountMinor)
    }

    @Test fun wildlyDifferentAmountsAreNotRecurring() {
        assertTrue(detect(monthly("Grocer", 10000, 90000, 20000)).isEmpty())
    }

    @Test fun lapsedChargesAreNotSuggested() {
        assertTrue(detect(monthly("Old gym", 90000, 90000, 90000, from = LocalDate(2025, 1, 5))).isEmpty())
    }

    @Test fun reviewIncomeTransfersAndSharedChargesAreIgnored() {
        val review = monthly("A", 100, 100, 100).map { it.copy(status = TransactionStatus.NEEDS_REVIEW) }
        val income = monthly("B", 100, 100, 100).map { it.copy(type = TransactionType.INCOME) }
        val transfers = monthly("C", 100, 100, 100).map { it.copy(type = TransactionType.TRANSFER) }
        val shared = monthly("D", 100, 100, 100)
        assertTrue(detect(review + income + transfers + shared, shares = listOf(PurchaseShare(shared[1].id, 1, 50))).isEmpty())
    }

    @Test fun aFullyRefundedChargeBreaksTheRunAndAPartialRefundLowersTheNetAmount() {
        val rows = monthly("Spotify", 15000, 15000, 15000)
        assertTrue(detect(rows, refunds = listOf(PurchaseRefund(rows[2].id, 99, 15000, 0))).isEmpty())
        val partial = detect(rows, refunds = listOf(PurchaseRefund(rows[2].id, 99, 1000, 0))).single()
        assertEquals(14000L, partial.amountMinor)
        assertTrue(partial.amountVaries)
    }

    @Test fun sameDayDuplicatesCountOnce() {
        val rows = monthly("Netflix", 54900, 54900) + spend("Netflix", LocalDate(2026, 3, 5), 54900)
        assertTrue(detect(rows).isEmpty())
    }

    @Test fun monthEndPreviewMatchesTheDatesOfTheBillItCreates() {
        val rows = listOf(LocalDate(2026, 1, 31), LocalDate(2026, 2, 28), LocalDate(2026, 3, 31)).map { spend("Rent", it, 500000) }
        val found = detect(rows).single()
        val bill = found.toBill(today.atStartOfDayIn(zone))
        assertEquals(found.nextDates, (0..2).map { bill.occurrence(it) })
    }

    @Test fun chargesAlreadyPayingABillOrDebtAreNotSuggestedAgain() {
        val rows = monthly("Loan", 100000, 100000, 100000)
        assertTrue(recurringSuggestions(rows, emptyList(), emptyList(), emptyList(), emptySet(), today, zone, rows.map { it.id }.toSet()).isEmpty())
    }

    @Test fun aMerchantThatAlreadyHasABillOrWasDismissedIsSkipped() {
        val rows = monthly("Netflix", 54900, 54900, 54900)
        val bill = Bill(name = "NETFLIX ", amountMinor = 1, startsOn = today, repeat = BillRepeat.MONTHLY, status = TransactionStatus.NEEDS_REVIEW, createdAt = rows[0].occurredAt)
        assertTrue(detect(rows, bills = listOf(bill)).isEmpty())
        assertTrue(detect(rows, dismissed = setOf(recurringKey("netflix", BillRepeat.MONTHLY))).isEmpty())
    }

    @Test fun approvingBuildsAConfirmedBillOnTheFirstPreviewedDate() {
        val bill = detect(monthly("Netflix", 54900, 54900, 54900)).single().toBill(today.atStartOfDayIn(zone))
        assertEquals(TransactionStatus.CONFIRMED, bill.status)
        assertEquals(LocalDate(2026, 6, 5), bill.startsOn)
        assertEquals(54900L, bill.amountMinor)
    }

    @Test fun weeklyChargesAreDetectedButFortnightlyAreNot() {
        val weekly = (0..2).map { spend("Laundry", LocalDate(2026, 4, 22).plus7(it), 30000) }
        assertEquals(BillRepeat.WEEKLY, detect(weekly).single().repeat)
        assertTrue(detect((0..2).map { spend("Payroll tip", LocalDate(2026, 4, 12).plus7(it * 2), 30000) }).isEmpty())
    }

    @Test fun aChangedLatestChargeIsFlaggedOnAConfirmedBillUntilDismissed() {
        val rows = monthly("Netflix", 54900, 54900, 64900)
        val bill = Bill(id = 4, name = "Netflix", amountMinor = 54900, startsOn = LocalDate(2026, 2, 5), repeat = BillRepeat.MONTHLY,
            status = TransactionStatus.CONFIRMED, createdAt = rows[0].occurredAt)
        val change = priceChanges(rows, emptyList(), emptyList(), listOf(bill), emptySet(), zone).single()
        assertEquals(64900L, change.chargedMinor)
        assertTrue(priceChanges(rows, emptyList(), emptyList(), listOf(bill), setOf(change.key), zone).isEmpty())
        assertTrue(priceChanges(rows, emptyList(), emptyList(), listOf(bill.copy(amountMinor = 64900)), emptySet(), zone).isEmpty())
        assertTrue(priceChanges(rows, emptyList(), emptyList(), listOf(bill.copy(repeat = BillRepeat.ONCE)), emptySet(), zone).isEmpty())
    }

    private fun LocalDate.plus7(n: Int) = kotlinx.datetime.LocalDate.fromEpochDays(toEpochDays() + 7 * n)
}
