package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import ph.notifly.domain.model.*

class YearProgressTest {
    private val zone = TimeZone.UTC
    private val today = LocalDate(2026, 3, 15)
    private fun row(date: String, amount: Long, type: TransactionType = TransactionType.EXPENSE,
        status: TransactionStatus = TransactionStatus.CONFIRMED, id: Long = 1) = Transaction(
        id = id, title = "[TEST] Review", amountMinor = amount, type = type, status = status,
        category = "Food", occurredAt = LocalDate.parse(date).atStartOfDayIn(zone), sourceApp = null, captureId = null, accountId = 1)
    private fun progress(rows: List<Transaction>, cap: Long? = null, debts: List<DebtStatus> = emptyList()) =
        yearProgress(rows, yearInsights(rows, 2026, today, zone), today, zone, cap, debts)

    @Test fun emptyAndPendingRecordsNeverInventWins() {
        assertTrue(progress(emptyList(), 100).wins.isEmpty())
        val pending = progress(listOf(row("2026-01-01", 100, status = TransactionStatus.NEEDS_REVIEW)), 100)
        assertTrue(pending.wins.isEmpty())
        assertEquals("Start with one check.", pending.suggestions.single().title)
    }

    @Test fun oneCentSurplusAndOneConfirmedRecordAreWorthAcknowledging() {
        val result = progress(listOf(row("2026-01-01", 1, TransactionType.INCOME)))
        assertEquals(1L, result.wins.first().amountMinor)
        assertTrue(result.wins.last().detail.startsWith("1 confirmed transaction."))
        assertTrue(result.suggestions.any { it.title == "Give spare money a job." })
        val expense = progress(listOf(row("2026-01-01", 1)))
        assertTrue(expense.wins.all { it.amountMinor == null })
        assertTrue(expense.suggestions.any { it.title == "Make room, gently." })
    }

    @Test fun budgetComparisonUsesMatchingCompletedMonthsAndCurrentLimit() {
        val rows = listOf(row("2025-01-01", 101), row("2025-02-01", 100),
            row("2026-01-01", 100), row("2026-02-01", 101), row("2026-03-01", 1),
            row("2026-04-01", 1), row("2026-01-01", 99, status = TransactionStatus.NEEDS_REVIEW))
        val detail = progress(rows, 100).wins.first().detail
        assertTrue(detail.startsWith("1 of 2 completed months"))
        assertFalse(detail.contains("more than"))
        val improved = progress(rows.filterNot { it.occurredAt == LocalDate(2026, 2, 1).atStartOfDayIn(zone) } +
            row("2026-02-01", 100), 100).wins.first().detail
        assertTrue(improved.contains("1 more than 2025 across 2 matching months"))
        assertTrue(progress(rows, 0).wins.none { it.title == "Room to breathe." })
    }

    @Test fun futureYearsCannotEarnCompletedMonthBudgetWins() {
        val rows = listOf(row("2027-01-01", 1), row("2026-01-01", 1), row("2025-12-31", 1))
        fun review(year: Int) = yearProgress(rows, yearInsights(rows, year, today, zone), today, zone, 100, emptyList())
        assertTrue(review(2027).wins.none { it.title == "Room to breathe." })
        assertTrue(review(2026).wins.single { it.title == "Room to breathe." }.detail.startsWith("1 of 1 completed months"))
        assertTrue(review(2025).wins.single { it.title == "Room to breathe." }.detail.startsWith("1 of 1 completed months"))
    }

    @Test fun missingMonthsAreNotBudgetWinsAndTransferFeesCount() {
        val rows = listOf(row("2026-01-01", 1000, TransactionType.TRANSFER).copy(feeMinor = 101),
            row("2026-02-01", 100, TransactionType.INCOME))
        assertTrue(progress(rows, 100).wins.first().detail.startsWith("1 of 2 completed months"))
        assertFalse(progress(rows, 100).wins.first().detail.contains("more than"))
    }

    @Test fun debtPaymentsUsePartialCreditsConfirmedStatusAndComparableDates() {
        val payment = row("2026-02-01", 200, id = 1)
        val earlier = row("2025-02-01", 75, id = 2)
        val later = row("2025-03-16", 999, id = 3)
        val pending = row("2026-02-01", 999, status = TransactionStatus.NEEDS_REVIEW, id = 4)
        val future = row("2026-03-16", 999, id = 5)
        val debt = Debt(id = 1, name = "[TEST] Loan", direction = DebtDirection.I_OWE,
            kind = DebtKind.OPEN, principalMinor = 1000, totalPayableMinor = 1000,
            createdAt = earlier.occurredAt)
        val payments = listOf(payment, earlier, later, pending, future)
        val status = DebtStatus(debt, payments, mapOf(1L to 50L))
        val result = progress(payments, debts = listOf(status))
        assertEquals(50L, result.wins.first().amountMinor)
        assertTrue(result.wins.first().detail.contains(money(75)))
        assertTrue(result.wins.first().detail.contains("same period of 2025"))
        assertTrue(result.suggestions.any { it.title == "Keep the next payment in sight." })
        assertFalse(progress(payments, debts = listOf(status.copy(debt = debt.copy(direction = DebtDirection.OWED_TO_ME))))
            .wins.any { it.title == "Little by little, paid." })
    }

    @Test fun sharedDebtPayoffDatesIncludeRefundsAndSubtractReturns() {
        val purchase = row("2026-01-01", 1000, id = 1)
        val payment = row("2026-01-02", 300, TransactionType.INCOME, id = 2)
        val returned = row("2026-01-03", 100, id = 3)
        val refund = row("2026-02-01", 200, TransactionType.INCOME, id = 4)
        val debt = Debt(id = 7, name = "[TEST] shared", direction = DebtDirection.OWED_TO_ME, kind = DebtKind.OPEN,
            principalMinor = 400, totalPayableMinor = 400, createdAt = purchase.occurredAt)
        val shares = listOf(PurchaseShare(1, 7, 400))
        val refunds = listOf(PurchaseRefund(1, 4, 0, 200))
        val rows = listOf(purchase, payment, returned, refund)
        val links = listOf(DebtPayment(debtId = 7, transactionId = 2, linkedAt = payment.occurredAt),
            DebtPayment(debtId = 7, transactionId = 3, linkedAt = returned.occurredAt))
        val status = debtStatuses(listOf(debt), links, rows, today, shares, refunds).single()
        assertEquals(LocalDate(2026, 2, 1), debtPaidOffOn(status, zone, shares, refunds, rows))
    }

    @Test fun largeSharedRefundCanCrossThePayoffThresholdWithoutOverflow() {
        val payment = row("2026-01-01", Long.MAX_VALUE - 1, TransactionType.INCOME, id = 2)
        val refund = row("2026-02-01", 2, TransactionType.INCOME, id = 3)
        val debt = Debt(id = 7, name = "[TEST] shared", direction = DebtDirection.OWED_TO_ME, kind = DebtKind.OPEN,
            principalMinor = Long.MAX_VALUE, totalPayableMinor = Long.MAX_VALUE, createdAt = payment.occurredAt)
        val status = DebtStatus(debt, listOf(payment), sharedPurchase = true, refundedMinor = 2)
        assertEquals(LocalDate(2026, 2, 1), debtPaidOffOn(status, zone, listOf(PurchaseShare(1, 7, Long.MAX_VALUE)),
            listOf(PurchaseRefund(1, 3, 0, 2)), listOf(payment, refund)))
    }

    @Test fun leapDayComparisonClampsToPreviousFebruaryEnd() {
        val leapDay = LocalDate(2028, 2, 29)
        val rows = listOf(row("2028-02-29", 10), row("2027-02-28", 20, id = 2), row("2027-03-01", 90, id = 3))
        val debt = Debt(name = "[TEST] Loan", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN,
            principalMinor = 1000, totalPayableMinor = 1000, createdAt = rows.last().occurredAt)
        val result = yearProgress(rows, yearInsights(rows, 2028, leapDay, zone), leapDay, zone, null, listOf(DebtStatus(debt, rows)))
        assertTrue(result.wins.first().detail.contains(money(20)))
    }

    @Test fun laterContributionsDoNotChangeAnEarlierGoalRecap() {
        val goal = Goal(id = 8, name = "[TEST] Trip", targetMinor = 1000, plan = GoalPlan.BY_CONTRIBUTION,
            perCadenceMinor = 100, createdAt = kotlin.time.Instant.fromEpochMilliseconds(0), startedOn = LocalDate(2025, 1, 1))
        fun entry(date: String, amount: Long, id: Long) = GoalEntry(id = id, goalId = goal.id,
            kind = GoalEntryKind.SET_ASIDE, amountMinor = amount, on = LocalDate.parse(date), createdAt = kotlin.time.Instant.fromEpochMilliseconds(id))
        val beforeLaterContribution = yearGoals(2025, listOf(goal), listOf(entry("2025-12-20", 400, 1)))
        val withLaterContribution = yearGoals(2025, listOf(goal), listOf(entry("2025-12-20", 400, 1), entry("2026-02-01", 700, 2)))
        assertEquals(beforeLaterContribution, withLaterContribution)
        assertEquals(400L, withLaterContribution?.active?.single()?.setAsideMinor)
    }

}
