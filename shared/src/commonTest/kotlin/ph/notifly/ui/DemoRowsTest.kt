package ph.notifly.ui

import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.assertFailsWith
import ph.notifly.domain.model.linkedToDebts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.SplitLine
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.domain.model.TransactionType

class DemoRowsTest {
    private suspend fun TransactionRepository.splitOff(row: Transaction, minor: Long) = allocate(listOf(row),
        listOf(SplitLine(row.amountMinor - minor, row.category, row.categoryId, row.note, row.id), SplitLine(minor, row.category, row.categoryId, row.note)))

    @Test fun demoSplitRejectsLiveBillAndDebtLinksWithoutChangingRows() = runTest {
        val rows = demoRows(Random(7))
        val bills = DemoBills(rows)
        val debts = DemoDebts(rows)
        val transactions = DemoTransactions(rows, bills, debts)
        val linked = linkedToDebts(debts.observeDebts().first(), debts.observePayments().first()) +
            bills.observePayments().first().mapNotNull { it.transactionId }
        assertTrue(linked.isNotEmpty())
        for (row in rows.filter { it.id in linked }) {
            assertFailsWith<IllegalArgumentException> { transactions.splitOff(row, 1) }
            assertEquals(rows, transactions.observeAll().first())
        }
        val payment = bills.observePayments().first().first { it.transactionId != null }
        bills.unsettle(payment.id)
        val row = rows.first { it.id == payment.transactionId }
        if (row.id !in linkedToDebts(debts.observeDebts().first(), debts.observePayments().first())) {
            transactions.splitOff(row, 1)
            assertEquals(rows.size + 1, transactions.observeAll().first().size)
        }
    }
    @Test fun everySeedShowsReviewIncomeAndUniqueIds() {
        repeat(50) { seed ->
            val rows = demoRows(Random(seed))
            assertEquals(rows.size, rows.map { it.id }.toSet().size)
            assertTrue(rows.all { it.amountMinor > 0 })
            assertTrue(rows.any { it.status == TransactionStatus.NEEDS_REVIEW })
            assertTrue(rows.any { it.type == TransactionType.INCOME && it.status == TransactionStatus.CONFIRMED })
            assertTrue(rows.any { it.type == TransactionType.TRANSFER })
        }
    }

    @Test fun demoHistoryReachesBackPastAYear() {
        repeat(20) { seed ->
            val rows = demoRows(Random(seed))
            assertTrue((rows.maxOf { it.occurredAt } - rows.minOf { it.occurredAt }).inWholeDays > 300)
        }
    }
}
