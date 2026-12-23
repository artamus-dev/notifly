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
    @Test fun demoSplitLinesShareTheMissionTagAndRollBackTogether() = runTest {
        val rows = demoRows(Random(7))
        val bills = DemoBills(rows)
        val debts = DemoDebts(rows)
        val transactions = DemoTransactions(rows, bills, debts)
        val linked = linkedToDebts(debts.observeDebts().first(), debts.observePayments().first()) +
            bills.observePayments().first().mapNotNull { it.transactionId }
        val row = rows.first { it.id !in linked && it.type == TransactionType.EXPENSE && it.status == TransactionStatus.CONFIRMED &&
            it.amountMinor >= 2 && it.todoId == null }
        transactions.upsert(row.copy(todoId = 1))
        val ids = transactions.splitOff(transactions.byId(row.id)!!, 1)
        assertEquals(ids.associateWith { row.id }, transactions.observePurchaseAnchors().first())
        suspend fun tags() = ids.map { transactions.byId(it)!!.todoId }
        assertEquals(listOf<Long?>(1, 1), tags())
        transactions.upsert(transactions.byId(ids[1])!!.copy(todoId = 2))
        assertEquals(listOf<Long?>(2, 2), tags())
        assertFailsWith<IllegalStateException> {
            transactions.atomically {
                transactions.delete(ids[0])
                error("roll back")
            }
        }
        assertEquals(ids, transactions.splitGroup(ids[1]).map { it.id })
    }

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
    @Test fun demoSplitLinesShareStatusDeleteTogetherAndRestoreTogether() = runTest {
        val rows = demoRows(Random(7))
        val bills = DemoBills(rows)
        val debts = DemoDebts(rows)
        val transactions = DemoTransactions(rows, bills, debts)
        val linked = linkedToDebts(debts.observeDebts().first(), debts.observePayments().first()) +
            bills.observePayments().first().mapNotNull { it.transactionId }
        val row = rows.first { it.id !in linked && it.type == TransactionType.EXPENSE && it.status == TransactionStatus.NEEDS_REVIEW &&
            it.amountMinor >= 2 && it.identifiers.isNullOrEmpty() }
        val ids = transactions.splitOff(row, 1)
        // One status for every line, and amounts only change through the split editor.
        transactions.upsert(transactions.byId(row.id)!!.copy(status = TransactionStatus.CONFIRMED))
        assertEquals(listOf(TransactionStatus.CONFIRMED), ids.map { transactions.byId(it)!!.status }.distinct())
        assertFailsWith<IllegalArgumentException> { transactions.upsert(transactions.byId(ids[1])!!.copy(amountMinor = 5)) }
        val before = transactions.observeAll().first()
        val undo = transactions.deleteRecoverably(listOf(transactions.byId(ids[1])!!))
        assertTrue(ids.all { transactions.byId(it) == null })
        undo()
        assertEquals(ids, transactions.splitGroup(row.id).map { it.id })
        assertEquals(before.toSet(), transactions.observeAll().first().toSet())
        transactions.delete(ids[1])
        assertTrue(ids.all { transactions.byId(it) == null })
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

    @Test fun demoDollarAccountAddsConfirmedDollarRowsWithoutTouchingPesoRows() = runTest {
        val rows = demoRows(Random(7))
        val dollars = rows.filter { it.currency == "USD" }
        val pesos = rows.filter { it.currency == "PHP" }
        assertEquals(3, dollars.size)
        assertTrue(dollars.all { it.status == TransactionStatus.CONFIRMED && it.accountId == 5L })
        assertEquals((1L..pesos.size).toList(), pesos.map { it.id })
        assertTrue(dollars.all { it.id > pesos.size })
        val account = DemoLedger(DemoTransactions(rows)).observeAccounts().first().single { it.id == 5L }
        assertEquals("USD", account.currency)
        assertTrue(account.linkedApps.isEmpty())
        account.validate()
    }

    @Test fun demoHistoryReachesBackPastAYear() {
        repeat(20) { seed ->
            val rows = demoRows(Random(seed))
            assertTrue((rows.maxOf { it.occurredAt } - rows.minOf { it.occurredAt }).inWholeDays > 300)
        }
    }
}
