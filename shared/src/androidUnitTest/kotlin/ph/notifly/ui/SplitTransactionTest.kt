package ph.notifly.ui

import androidx.room.Room
import androidx.room.useWriterConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.data.local.toEntity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock

@RunWith(RobolectricTestRunner::class)
class SplitTransactionTest {
    @Test fun historicalSplitInheritsArchivedReferencesWithoutAllowingNewEntries() = runTest {
        for (status in listOf(TransactionStatus.CONFIRMED, TransactionStatus.NEEDS_REVIEW)) {
            val h = harness()
            try {
                h.seed()
                val original = source(h, status = status)
                val dao = h.db.transactionDao()
                val account = dao.accountById(original.accountId)!!
                val category = dao.categoryById(original.categoryId!!)!!
                h.db.ledgerDao().upsertAccount(account.copy(archived = true))
                h.db.ledgerDao().upsertCategory(category.copy(archived = true))
                val net = h.transactions.observeConfirmedNetMinor().first()
                val childId = h.transactions.split(original, 2_000)
                val child = h.transactions.byId(childId)!!
                assertEquals(original.accountId, child.accountId)
                assertEquals(original.categoryId, child.categoryId)
                assertEquals(status, child.status)
                assertEquals(8_000L, h.transactions.byId(original.id)!!.amountMinor)
                assertEquals(2_000L, child.amountMinor)
                assertEquals(net, h.transactions.observeConfirmedNetMinor().first())
                assertEquals(status == TransactionStatus.CONFIRMED, dao.pendingChanges().any { it.transactionId == childId })
                val queue = dao.pendingChanges()
                assertFailsWith<IllegalArgumentException> { h.transactions.upsert(child.copy(id = 0)) }
                assertEquals(2, dao.all().size)
                assertEquals(queue, dao.pendingChanges())
                h.db.ledgerDao().upsertAccount(account)
                assertFailsWith<IllegalArgumentException> { h.transactions.upsert(child.copy(id = 0)) }
                assertEquals(2, dao.all().size)
            } finally { h.close() }
        }
    }
    @Test fun futurePurchaseCannotBeSplitIntoTwoCountedPurchases() = runTest {
        val h = harness()
        try {
            h.seed()
            val zone = TimeZone.currentSystemDefault()
            val future = Clock.System.now() + kotlin.time.Duration.parse("60d")
            val id = h.transactions.upsert(source(h).copy(occurredAt = future))
            val original = h.transactions.byId(id)!!
            val day = Clock.System.now().toLocalDateTime(zone).date
            h.db.plannerDao().upsertTodo(Todo(1, "[TEST] Monthly purchases", TodoPeriod.MONTHLY,
                TodoKind.SPEND_COUNT, targetCount = 2, startedOn = day, createdAt = Clock.System.now()).toEntity())
            val queue = h.db.transactionDao().pendingChanges()
            assertFailsWith<IllegalArgumentException> { h.transactions.split(original, 5_000) }
            assertEquals(original, h.transactions.byId(id))
            assertEquals(1, h.db.transactionDao().all().size)
            assertEquals(queue, h.db.transactionDao().pendingChanges())
        } finally { h.close() }
    }
    @Test fun spendingTotalIsPreservedAndPurchaseCountingRejectsSplit() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val zone = TimeZone.currentSystemDefault()
            val day = original.occurredAt.toLocalDateTime(zone).date
            val total = Todo(1, "[TEST] Total", TodoPeriod.DAILY, TodoKind.SPEND_TOTAL,
                targetMinor = 20_000, startedOn = day, createdAt = Clock.System.now())
            h.db.plannerDao().upsertTodo(total.toEntity())
            val before = todoProgress(total, h.transactions.observeAll().first(), emptyList(), day, zone).doneMinor
            h.transactions.split(original, 2_000)
            assertEquals(before, todoProgress(total, h.transactions.observeAll().first(), emptyList(), day, zone).doneMinor)
            val count = total.copy(id = 2, kind = TodoKind.SPEND_COUNT, targetMinor = null, targetCount = 3)
            h.db.plannerDao().upsertTodo(count.toEntity())
            val remainder = h.transactions.byId(original.id)!!
            assertFailsWith<IllegalArgumentException> { h.transactions.split(remainder, 1) }
            assertEquals(2, h.db.transactionDao().all().size)
        } finally { h.close() }
    }

    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())

    private suspend fun source(h: LedgerHarness, amount: Long = 10_000,
        type: TransactionType = TransactionType.EXPENSE, status: TransactionStatus = TransactionStatus.CONFIRMED): Transaction {
        val id = h.transactions.upsert(Transaction(title = "[TEST] Split", amountMinor = amount, type = type,
            status = status, category = "Other", occurredAt = Clock.System.now(), sourceApp = "[TEST] app", captureId = 25, accountId = 1))
        return h.transactions.byId(id)!!
    }

    @Test fun exactSplitPreservesConfirmedNetAndReviewStatusAtLongBoundary() = runTest {
        for (type in listOf(TransactionType.EXPENSE, TransactionType.INCOME)) for (status in TransactionStatus.entries) {
            val h = harness()
            try {
                h.seed()
                val original = source(h, Long.MAX_VALUE, type, status)
                val net = h.transactions.observeConfirmedNetMinor().first()
                if (status == TransactionStatus.DUPLICATE) {
                    val queue = h.db.transactionDao().pendingChanges()
                    assertFailsWith<IllegalArgumentException> { h.transactions.split(original, 1) }
                    assertEquals(listOf(original), h.transactions.observeAll().first())
                    assertEquals(net, h.transactions.observeConfirmedNetMinor().first())
                    assertEquals(queue, h.db.transactionDao().pendingChanges())
                    continue
                }
                val childId = h.transactions.split(original, 1)
                val remainder = h.transactions.byId(original.id)!!
                val child = h.transactions.byId(childId)!!
                assertEquals(Long.MAX_VALUE - 1, remainder.amountMinor)
                assertEquals(1L, child.amountMinor)
                assertEquals(Long.MAX_VALUE, remainder.amountMinor + child.amountMinor)
                assertEquals(net, h.transactions.observeConfirmedNetMinor().first())
                assertEquals(status, child.status)
                assertEquals(type, child.type)
                assertEquals(original.accountId, child.accountId)
                assertEquals(25L, remainder.captureId)
                assertNull(child.captureId)
                assertNull(child.identifiers)
                assertNull(child.sourceApp)
                if (status == TransactionStatus.NEEDS_REVIEW) assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
            } finally { h.close() }
        }
    }

    @Test fun failureRollsBackBothMoneyAndQueueThenRetryCommitsOnlyOnce() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val queue = h.db.transactionDao().pendingChanges()
            h.db.useWriterConnection { it.usePrepared("CREATE TRIGGER fail_split BEFORE INSERT ON transactions WHEN NEW.captureId IS NULL BEGIN SELECT RAISE(ABORT, 'test failure'); END") { s -> s.step() } }
            assertFails { h.transactions.split(original, 1_000) }
            assertEquals(original, h.transactions.byId(original.id))
            assertEquals(1, h.db.transactionDao().all().size)
            assertEquals(queue, h.db.transactionDao().pendingChanges())
            h.db.useWriterConnection { it.usePrepared("DROP TRIGGER fail_split") { s -> s.step() } }
            h.transactions.split(original, 1_000)
            assertFailsWith<IllegalArgumentException> { h.transactions.split(original, 1_000) }
            assertEquals(2, h.db.transactionDao().all().size)
        } finally { h.close() }
    }

    @Test fun invalidAmountsAndChangedSourceNeverWrite() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            for (minor in listOf(Long.MIN_VALUE, -1, 0, original.amountMinor, Long.MAX_VALUE))
                assertFailsWith<IllegalArgumentException> { h.transactions.split(original, minor) }
            h.transactions.upsert(original.copy(title = "[TEST] changed"))
            assertFailsWith<IllegalArgumentException> { h.transactions.split(original, 1) }
            assertEquals(1, h.db.transactionDao().all().size)
            assertEquals(original.amountMinor, h.transactions.byId(original.id)!!.amountMinor)
        } finally { h.close() }
    }

    @Test fun linkedDebtAndBillCannotBeSplit() = runTest {
        val h = harness()
        try {
            h.seed()
            val payment = source(h)
            h.debts.link(h.debt("[TEST] Debt"), payment.id, null)
            assertFailsWith<IllegalArgumentException> { h.transactions.split(payment, 1) }
            val billPayment = source(h)
            val day = LocalDate(2026, 11, 1)
            val bill = h.bills.save(Bill(name = "[TEST] Bill", amountMinor = 10_000, accountId = 1,
                startsOn = day, repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = Clock.System.now()))
            h.bills.settle(bill, day, billPayment.id)
            assertFailsWith<IllegalArgumentException> { h.transactions.split(billPayment, 1) }
            assertEquals(2, h.db.transactionDao().all().size)
        } finally { h.close() }
    }
}
