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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.BillRepository
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BillQuickPayTest {
    private val zone = TimeZone.currentSystemDefault()
    private val today = Clock.System.now().toLocalDateTime(zone).date
    private val due = LocalDate(2026, 1, 15)

    private class Paying(val h: LedgerHarness, val billId: Long) {
        val events = mutableListOf<UiEvent>()
        val errors = mutableListOf<String?>()
        val models = mutableListOf<BillsModel>()
    }

    private fun TestScope.model(p: Paying, bills: BillRepository = p.h.bills) =
        BillsModel(bills, p.h.transactions, p.h.ledger, p.h.preferences, p.h.debts).also { model ->
            p.models += model
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { p.events += it } }
        }

    private fun paying(block: suspend TestScope.(Paying) -> Unit) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build())
        var models = emptyList<BillsModel>()
        try {
            h.seed()
            val billId = h.bills.save(Bill(name = "[TEST] power", amountMinor = 20_005, accountId = 1, startsOn = due,
                repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = Clock.System.now()))
            val p = Paying(h, billId)
            models = p.models
            block(p)
        } finally {
            models.forEach { it.viewModelScope.cancel() }
            h.close()
            Dispatchers.resetMain()
        }
    }

    private suspend fun BillsModel.pay(p: Paying, account: Long? = 1, date: LocalDate = today) =
        record(p.billId, due, account, date) { p.errors += it }.join()

    private suspend fun Paying.assertNothingWritten() {
        assertTrue(h.db.transactionDao().all().isEmpty())
        assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
        assertTrue(h.db.billDao().paymentsFor(billId).isEmpty())
        assertTrue(events.filterIsInstance<UiEvent.Message>().none { it.undoable })
    }

    @Test fun recordsOneConfirmedExpenseAndSettlesTheOccurrence() = paying { p ->
        val before = Clock.System.now()
        model(p).pay(p)

        assertEquals(listOf<String?>(null), p.errors)
        val saved = p.h.transactions.observeAll().first().single()
        assertEquals("[TEST] power", saved.title)
        assertEquals(20_005L, saved.amountMinor)
        assertEquals(TransactionType.EXPENSE, saved.type)
        assertEquals(TransactionStatus.CONFIRMED, saved.status)
        assertEquals("Bills", saved.category)
        val category = p.h.ledger.observeCategories().first().single { it.type == TransactionType.EXPENSE && it.name == "Bills" }
        assertEquals(category.id, saved.categoryId)
        assertEquals(1L, saved.accountId)
        assertNull(saved.toAccountId)
        assertNull(saved.sourceApp)
        assertNull(saved.captureId)
        assertEquals("PHP", saved.currency)
        // Room keeps milliseconds.
        assertTrue(saved.occurredAt.toEpochMilliseconds() in before.toEpochMilliseconds()..Clock.System.now().toEpochMilliseconds())
        val payment = p.h.db.billDao().paymentsFor(p.billId).single()
        assertEquals(saved.id, payment.transactionId)
        assertEquals(due.toEpochDays(), payment.dueOnDay)
        assertEquals(1, p.h.db.billDao().byId(p.billId)!!.settled)
        assertEquals("[TEST] power marked paid", p.events.filterIsInstance<UiEvent.Message>().single().text)
    }

    @Test fun anotherDayIsStoredAtMidnight() = paying { p ->
        val earlier = today.minus(3, DateTimeUnit.DAY)
        model(p).pay(p, date = earlier)

        val local = p.h.transactions.observeAll().first().single().occurredAt.toLocalDateTime(zone)
        assertEquals(earlier, local.date)
        assertEquals(LocalTime(0, 0), local.time)
    }

    @Test fun undoRemovesTheTransactionAndRestoresTheDueDate() = paying { p ->
        model(p).pay(p)
        p.events.filterIsInstance<UiEvent.Message>().single().onUndo!!()

        assertTrue(p.h.db.transactionDao().all().isEmpty())
        assertTrue(p.h.db.billDao().paymentsFor(p.billId).isEmpty())
        assertEquals(due, p.h.bills.byId(p.billId)!!.nextDue)
    }

    @Test fun aSecondCallForTheSameOccurrenceWritesNothing() = paying { p ->
        val model = model(p)
        model.pay(p)
        model.pay(p)

        assertEquals(listOf(null, "This bill changed. No payment was recorded; try again."), p.errors)
        assertEquals(1, p.h.db.transactionDao().all().size)
        assertEquals(1, p.h.db.billDao().paymentsFor(p.billId).size)
    }

    @Test fun aDoubleTapRecordsOnce() = paying { p ->
        val model = model(p)
        val first = model.record(p.billId, due, 1, today) { p.errors += it }
        val second = model.record(p.billId, due, 1, today) { p.errors += it }
        first.join(); second.join()

        assertEquals(listOf<String?>(null), p.errors)
        assertEquals(1, p.h.db.transactionDao().all().size)
        assertFalse(model.recording.value)
    }

    @Test fun concurrentCallsFromTwoScreensRecordOnce() = paying { p ->
        val first = model(p).record(p.billId, due, 1, today) { p.errors += it }
        val second = model(p).record(p.billId, due, 1, today) { p.errors += it }
        first.join(); second.join()

        assertEquals(1, p.errors.count { it == null })
        assertEquals(1, p.h.db.transactionDao().all().size)
        assertEquals(1, p.h.db.billDao().paymentsFor(p.billId).size)
    }

    @Test fun aDeletedBillWritesNothing() = paying { p ->
        p.h.bills.delete(p.billId)
        model(p).pay(p)

        assertEquals(listOf<String?>("This bill changed. No payment was recorded; try again."), p.errors)
        p.assertNothingWritten()
    }

    @Test fun anUnconfirmedBillWritesNothing() = paying { p ->
        p.h.bills.save(p.h.bills.byId(p.billId)!!.copy(status = TransactionStatus.NEEDS_REVIEW))
        model(p).pay(p)

        assertEquals(listOf<String?>("This bill changed. No payment was recorded; try again."), p.errors)
        p.assertNothingWritten()
    }

    @Test fun aBillReplacedWithADebtWritesNothing() = paying { p ->
        p.h.bills.markReplaced(p.billId, p.h.debt("[TEST] loan"))
        model(p).pay(p)

        assertEquals(listOf<String?>("This bill changed. No payment was recorded; try again."), p.errors)
        p.assertNothingWritten()
    }

    @Test fun noAccountAnArchivedOneAndAForeignOneAreRefused() = paying { p ->
        p.h.db.ledgerDao().saveAccount(Account(2, "[TEST] old", AccountType.WALLET, archived = true))
        p.h.db.ledgerDao().saveAccount(Account(3, "[TEST] dollars", AccountType.BANK, currency = "USD"))
        val model = model(p)
        for (account in listOf(null, 2L, 3L, 99L)) model.pay(p, account = account)

        assertEquals(List<String?>(4) { "Choose an account." }, p.errors)
        p.assertNothingWritten()
    }

    @Test fun aRejectedSettlementRollsTheTransactionBack() = paying { p ->
        val rejecting = object : BillRepository by p.h.bills {
            override suspend fun settle(billId: Long, dueOn: LocalDate, transactionId: Long?) = -1L
        }
        model(p, rejecting).pay(p)

        assertEquals(listOf<String?>("This bill changed. No payment was recorded; try again."), p.errors)
        p.assertNothingWritten()
    }

    @Test fun aFailedWriteRollsBackAndReportsIt() = paying { p ->
        val failing = object : BillRepository by p.h.bills {
            override suspend fun settle(billId: Long, dueOn: LocalDate, transactionId: Long?): Long = throw IllegalStateException("write failed")
        }
        model(p, failing).pay(p)

        assertEquals(listOf<String?>("Couldn't save or load data. Try again."), p.errors)
        p.assertNothingWritten()
    }
}
