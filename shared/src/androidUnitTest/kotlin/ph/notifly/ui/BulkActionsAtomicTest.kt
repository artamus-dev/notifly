package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BulkActionsAtomicTest {
    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())

    private fun row(title: String, status: TransactionStatus) = Transaction(title = title, amountMinor = 10_000, type = TransactionType.EXPENSE,
        status = status, category = "Other", occurredAt = Clock.System.now(), sourceApp = "GCash", captureId = null, accountId = 1)

    private suspend fun TransactionsModel.awaitIdle() = withContext(Dispatchers.Default) { withTimeout(15_000) { batchBusy.first { !it } } }

    @Test fun thirdRowFailureRollsBackTheWholeConfirmAndKeepsTheSelection() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        val failing = object : TransactionRepository by h.transactions {
            var writes = 0
            override suspend fun upsert(transaction: Transaction): Long {
                check(++writes != 3) { "[TEST] third write failed" }
                return h.transactions.upsert(transaction)
            }
        }
        val model = TransactionsModel(failing, h.ledger, h.bills, debts = h.debts)
        try {
            h.seed()
            val ids = (1..3).map { h.transactions.upsert(row("[TEST] review $it", TransactionStatus.NEEDS_REVIEW)) }
            val rows = ids.map { h.transactions.byId(it)!! }
            // Reloading now protects stale selections; inject a storage failure after two real writes.
            val events = mutableListOf<UiEvent>()
            val collector = backgroundScopeLaunch(model, events)
            var done = 0

            model.confirmAll(rows) { done++ }
            model.awaitIdle()

            assertEquals(0, done, "selection must stay when the batch fails")
            assertEquals(List(3) { TransactionStatus.NEEDS_REVIEW }, ids.map { h.transactions.byId(it)!!.status })
            assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
            assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
            assertEquals(1, events.size)
            assertEquals("Couldn't save or load data. Please try again.", (events.single() as UiEvent.Message).text)

            model.confirmAll(rows) { done++ }
            model.awaitIdle()
            assertEquals(1, done)
            assertEquals(List(3) { TransactionStatus.CONFIRMED }, ids.map { h.transactions.byId(it)!!.status })
            assertEquals(3, h.db.transactionDao().pendingChanges().size)
            collector.cancel()
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun thirdRowDeleteFailureRestoresEarlierDeletesBillPaymentsAndDebtLinks() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val ids = (1..3).map { h.transactions.upsert(row("[TEST] confirmed $it", TransactionStatus.CONFIRMED)) }
            val start = LocalDate(2026, 1, 15)
            val billId = h.bills.save(Bill(name = "[TEST] bill", amountMinor = 10_000, accountId = 1, startsOn = start,
                repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = Clock.System.now()))
            h.bills.settle(billId, start, ids[0])
            val debtId = h.debt("[TEST] debt")
            h.debts.link(debtId, ids[1], 4_000)
            val queueBefore = h.db.transactionDao().pendingChanges()
            val deletes = mutableListOf<Long>()
            val failing = object : TransactionRepository by h.transactions {
                override suspend fun delete(id: Long) {
                    if (deletes.size == 2) throw IllegalStateException("storage failed")
                    deletes += id
                    h.transactions.delete(id)
                }
            }
            val model = TransactionsModel(failing, h.ledger, h.bills, debts = h.debts)
            val events = mutableListOf<UiEvent>()
            val collector = backgroundScopeLaunch(model, events)
            var done = 0
            try {
                model.deleteAll(ids.map { h.transactions.byId(it)!! }) { done++ }
                model.awaitIdle()

                assertEquals(0, done)
                assertEquals(2, deletes.size)
                assertEquals(ids.toSet(), h.db.transactionDao().all().map { it.id }.toSet())
                assertEquals(ids[0], h.db.billDao().paymentsFor(billId).single().transactionId)
                assertEquals(1, h.db.billDao().byId(billId)!!.settled)
                assertEquals(4_000L, h.db.debtDao().observePayments().first().single().creditedMinor)
                assertEquals(queueBefore, h.db.transactionDao().pendingChanges())
                assertEquals("Couldn't save or load data. Please try again.", (events.single() as UiEvent.Message).text)

                // Retrying without the failure removes everything together, with its settlement and link.
                deletes.clear()
                val plain = TransactionsModel(h.transactions, h.ledger, h.bills, debts = h.debts)
                try {
                    plain.deleteAll(ids.map { h.transactions.byId(it)!! }) { done++ }
                    plain.awaitIdle()
                    assertEquals(1, done)
                    assertTrue(h.db.transactionDao().all().isEmpty())
                    assertTrue(h.db.billDao().paymentsFor(billId).isEmpty())
                    assertTrue(h.db.debtDao().observePayments().first().isEmpty())
                } finally { plain.viewModelScope.cancel() }
            } finally { collector.cancel(); model.viewModelScope.cancel() }
        } finally { h.close(); Dispatchers.resetMain() }
    }

    private fun kotlinx.coroutines.CoroutineScope.backgroundScopeLaunch(model: TransactionsModel, into: MutableList<UiEvent>) =
        launch(UnconfinedTestDispatcher()) { model.events.collect { into += it } }
}
