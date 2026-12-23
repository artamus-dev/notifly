package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import ph.notifly.ui.monthInsights

class PersonalSpendingTest {
    private val day = LocalDate(2026, 11, 3)
    private fun row(id: Long, amount: Long, type: TransactionType, date: LocalDate = day,
                    status: TransactionStatus = TransactionStatus.CONFIRMED) = Transaction(
        id = id, title = "[TEST] $id", amountMinor = amount, type = type, status = status,
        category = "Food", occurredAt = date.atStartOfDayIn(TimeZone.UTC), sourceApp = null, captureId = null, accountId = 1)

    @Test fun sharedPurchaseAndRefundStayOnPurchaseDateAndRepaymentIsNotIncome() {
        val rows = listOf(row(1, 1000, TransactionType.EXPENSE), row(2, 300, TransactionType.INCOME, LocalDate(2026, 12, 1)),
            row(3, 400, TransactionType.INCOME), row(4, 200, TransactionType.INCOME))
        val adjusted = personalSpendingRows(rows, listOf(PurchaseShare(1, 7, 400)), listOf(PurchaseRefund(1, 2, 200, 100)),
            listOf(DebtPayment(debtId = 7, transactionId = 3, linkedAt = Instant.fromEpochMilliseconds(0))))
        assertEquals(400L, adjusted.first().amountMinor)
        assertEquals(setOf(1L, 4L), adjusted.map { it.id }.toSet())
        val month = monthInsights(adjusted, LocalDate(2026, 11, 30), TimeZone.UTC)
        assertEquals(400L, month.flow.spent)
        assertEquals(200L, month.flow.income)
        assertEquals(1000L, rows.first().amountMinor)
    }

    @Test fun missionUsesNetMinimumAndExclusionsArePerMission() {
        val rows = listOf(row(1, 1000, TransactionType.EXPENSE), row(2, 500, TransactionType.EXPENSE),
            row(3, 500, TransactionType.INCOME))
        val adjusted = personalSpendingRows(rows, listOf(PurchaseShare(1, 7, 400)), listOf(PurchaseRefund(2, 3, 500, 0)))
        val mission = Todo(1, "[TEST] mission", TodoPeriod.MONTHLY, TodoKind.SPEND_COUNT, targetCount = 1,
            minEachMinor = 700, startedOn = day, createdAt = Instant.fromEpochMilliseconds(0))
        assertFalse(todoProgress(mission, adjusted, emptyList(), day, TimeZone.UTC, emptyMap()).done)
        val lower = mission.copy(minEachMinor = 600)
        assertTrue(todoProgress(lower, adjusted, emptyList(), day, TimeZone.UTC, emptyMap()).done)
        val exclusions = listOf(MissionTransactionExclusion(1, 1))
        val excluded = todoProgress(lower, adjusted, emptyList(), day, TimeZone.UTC, emptyMap(), exclusions)
        assertFalse(excluded.done)
        assertFalse(excluded.canAttach(adjusted.first(), emptyList(), TimeZone.UTC))
        assertTrue(todoProgress(lower.copy(id = 2), adjusted, emptyList(), day, TimeZone.UTC, emptyMap(), exclusions).done)
    }

    @Test fun partialRepaymentsAndReturnsRetainTheUncreditedRemainder() {
        val rows = listOf(row(1, 1000, TransactionType.EXPENSE), row(2, 600, TransactionType.INCOME),
            row(3, 500, TransactionType.EXPENSE))
        val now = Instant.fromEpochMilliseconds(0)
        val adjusted = personalSpendingRows(rows, listOf(PurchaseShare(1, 7, 400)), emptyList(), listOf(
            DebtPayment(debtId = 7, transactionId = 2, linkedAt = now, creditedMinor = 400),
            DebtPayment(debtId = 7, transactionId = 3, linkedAt = now, creditedMinor = 300)))
        assertEquals(listOf(600L, 200L, 200L), adjusted.map { it.amountMinor })
        val month = monthInsights(adjusted, day, TimeZone.UTC)
        assertEquals(800L, month.flow.spent)
        assertEquals(200L, month.flow.income)
    }
}
