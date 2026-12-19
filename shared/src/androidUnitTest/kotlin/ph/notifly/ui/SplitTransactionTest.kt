package ph.notifly.ui

import androidx.room.Room
import androidx.room.useWriterConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
                val childId = h.split(original, 2_000)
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
            assertFailsWith<IllegalArgumentException> { h.split(original, 5_000) }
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
            h.split(original, 2_000)
            assertEquals(before, todoProgress(total, h.transactions.observeAll().first(), emptyList(), day, zone).doneMinor)
            val count = total.copy(id = 2, kind = TodoKind.SPEND_COUNT, targetMinor = null, targetCount = 3)
            h.db.plannerDao().upsertTodo(count.toEntity())
            assertFailsWith<IllegalArgumentException> { h.resplit(original.id, 7_000, 2_000, 1_000) }
            assertEquals(2, h.db.transactionDao().all().size)
        } finally { h.close() }
    }

    private fun line(of: Transaction, amount: Long, rowId: Long? = null) = SplitLine(amount, of.category, of.categoryId, of.note, rowId)

    private suspend fun LedgerHarness.split(original: Transaction, minor: Long): Long =
        transactions.allocate(listOf(original), listOf(line(original, original.amountMinor - minor, original.id), line(original, minor))).last()

    /** Line N continues stored row N; lines beyond the stored rows add rows. */
    private suspend fun LedgerHarness.resplit(id: Long, vararg amounts: Long): List<Long> {
        val group = transactions.splitGroup(id)
        return transactions.allocate(group, amounts.mapIndexed { i, amount -> line(group.first(), amount, group.getOrNull(i)?.id) })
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
                    assertFailsWith<IllegalArgumentException> { h.split(original, 1) }
                    assertEquals(listOf(original), h.transactions.observeAll().first())
                    assertEquals(net, h.transactions.observeConfirmedNetMinor().first())
                    assertEquals(queue, h.db.transactionDao().pendingChanges())
                    continue
                }
                val childId = h.split(original, 1)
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
            assertFails { h.split(original, 1_000) }
            assertEquals(original, h.transactions.byId(original.id))
            assertEquals(1, h.db.transactionDao().all().size)
            assertEquals(queue, h.db.transactionDao().pendingChanges())
            h.db.useWriterConnection { it.usePrepared("DROP TRIGGER fail_split") { s -> s.step() } }
            h.split(original, 1_000)
            assertFailsWith<IllegalArgumentException> { h.split(original, 1_000) }
            assertEquals(2, h.db.transactionDao().all().size)
        } finally { h.close() }
    }

    @Test fun invalidAmountsAndChangedSourceNeverWrite() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            for (minor in listOf(Long.MIN_VALUE, -1, 0, original.amountMinor, Long.MAX_VALUE))
                assertFailsWith<IllegalArgumentException> { h.split(original, minor) }
            h.transactions.upsert(original.copy(title = "[TEST] changed"))
            assertFailsWith<IllegalArgumentException> { h.split(original, 1) }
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
            assertFailsWith<IllegalArgumentException> { h.split(payment, 1) }
            val billPayment = source(h)
            val day = LocalDate(2026, 11, 1)
            val bill = h.bills.save(Bill(name = "[TEST] Bill", amountMinor = 10_000, accountId = 1,
                startsOn = day, repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = Clock.System.now()))
            h.bills.settle(bill, day, billPayment.id)
            assertFailsWith<IllegalArgumentException> { h.split(billPayment, 1) }
            assertEquals(2, h.db.transactionDao().all().size)
        } finally { h.close() }
    }

    private val reference = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] reference"))

    @Test fun multiLineSplitKeepsCaptureIdentityOnTheAnchorAndTheTotalExact() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = h.transactions.byId(h.transactions.upsert(source(h).copy(identifiers = reference)))!!.let { it }
            val net = h.transactions.observeConfirmedNetMinor().first()
            val ids = h.resplit(original.id, 6_000, 3_000, 1_000)
            assertEquals(3, ids.size)
            assertEquals(original.id, ids.first())
            val rows = ids.map { h.transactions.byId(it)!! }
            assertEquals(10_000L, rows.sumOf { it.amountMinor })
            assertEquals(net, h.transactions.observeConfirmedNetMinor().first())
            assertEquals(25L, rows.first().captureId)
            assertEquals(reference, rows.first().identifiers)
            rows.drop(1).forEach { assertNull(it.captureId); assertNull(it.identifiers) }
            assertEquals(ids, h.transactions.splitGroup(rows.last().id).map { it.id })
            assertEquals(ids.toSet(), h.db.transactionDao().pendingChanges().map { it.transactionId }.toSet())
        } finally { h.close() }
    }

    @Test fun recapturingTheOriginalTotalStillMatchesTheSplitPurchase() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = h.transactions.byId(h.transactions.upsert(source(h, status = TransactionStatus.NEEDS_REVIEW).copy(identifiers = reference)))!!
            h.resplit(original.id, 6_000, 4_000)
            val again = h.transactions.upsert(original.copy(id = 0, captureId = 26, amountMinor = 10_000))
            assertEquals(TransactionStatus.DUPLICATE, h.transactions.byId(again)!!.status)
            // The editor must see the same group, so the original purchase is offered as the one to keep.
            assertEquals(listOf(original.id, again), h.transactions.duplicateGroupOf(again).map { it.id })
            assertEquals(listOf(original.id, again), h.transactions.duplicateGroupOf(original.id).map { it.id })
        } finally { h.close() }
    }

    @Test fun deletingOneLineAlsoReleasesABillPaymentLinkedToAnotherLine() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val ids = h.resplit(original.id, 6_000, 4_000)
            val day = LocalDate(2026, 11, 1)
            val bill = h.bills.save(Bill(name = "[TEST] Bill", amountMinor = 4_000, accountId = 1,
                startsOn = day, repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = Clock.System.now()))
            h.bills.settle(bill, day, ids[1])
            assertEquals(1, h.db.transactionDao().billLinks(ids[1]))
            h.transactions.delete(ids[0])
            assertTrue(h.db.transactionDao().all().isEmpty())
            assertEquals(0, h.db.transactionDao().billLinks(ids[1]))
        } finally { h.close() }
    }

    @Test fun deletingASplitPurchaseFromItsEditorLeavesTheEditorAndOffersWholePurchaseUndo() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val ids = h.resplit(original.id, 6_000, 4_000)
            val editor = h.editor(ids[1]).also { it.startEditing() }
            val events = mutableListOf<UiEvent>()
            val collector = launch(kotlinx.coroutines.Dispatchers.Unconfined) { editor.events.collect { events += it } }
            editor.delete()
            withContext(kotlinx.coroutines.Dispatchers.Default) { withTimeout(15_000) { while (events.size < 2) kotlinx.coroutines.delay(10) } }
            collector.cancel()
            assertEquals(UiEvent.Navigate("transactions"), events[0])
            val message = events[1] as UiEvent.Message
            assertTrue(ids.all { h.transactions.byId(it) == null })
            message.onUndo!!.invoke()
            assertEquals(ids, h.transactions.splitGroup(original.id).map { it.id })
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun splitCannotCreateTwoCountedPurchasesInAMissionCategory() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val food = h.db.transactionDao().categoryByName("food", "EXPENSE")!!
            val zone = TimeZone.currentSystemDefault()
            val day = original.occurredAt.toLocalDateTime(zone).date
            h.db.plannerDao().upsertTodo(Todo(1, "[TEST] Food purchases", TodoPeriod.DAILY, TodoKind.SPEND_COUNT, categoryId = food.id,
                targetCount = 3, startedOn = day, createdAt = Clock.System.now()).toEntity())
            val lines = listOf(SplitLine(6_000, "Food", food.id, "", original.id), SplitLine(4_000, "Food", food.id, "", null))
            assertFailsWith<IllegalArgumentException> { h.transactions.allocate(listOf(original), lines) }
            assertEquals(1, h.db.transactionDao().all().size)
            // One Food line is still one purchase in a different category's split, so lines outside the mission are fine.
            h.transactions.allocate(listOf(original), listOf(line(original, 6_000, original.id), line(original, 4_000)))
            assertEquals(2, h.db.transactionDao().all().size)
        } finally { h.close() }
    }

    @Test fun newLineInheritsAnArchivedCategoryEvenWhenTheAnchorMovesToAnotherCategoryInTheSameSave() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val dao = h.db.transactionDao()
            val food = dao.categoryByName("food", "EXPENSE")!!
            h.db.ledgerDao().upsertCategory(dao.categoryById(original.categoryId!!)!!.copy(archived = true))
            val ids = h.transactions.allocate(listOf(original), listOf(
                SplitLine(6_000, "Food", food.id, "", original.id),
                SplitLine(4_000, original.category, original.categoryId, "", null)))
            assertEquals(food.id, h.transactions.byId(ids[0])!!.categoryId)
            assertEquals(original.categoryId, h.transactions.byId(ids[1])!!.categoryId)
        } finally { h.close() }
    }

    @Test fun reallocatingResizesRemovesAndCollapsesExactly() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val ids = h.resplit(original.id, 5_000, 3_000, 2_000)
            assertEquals(ids, h.resplit(original.id, 4_000, 4_000, 2_000))
            assertEquals(listOf(4_000L, 4_000L, 2_000L), h.transactions.splitGroup(original.id).map { it.amountMinor })
            h.resplit(original.id, 4_000, 6_000)
            assertNull(h.transactions.byId(ids.last()))
            assertEquals(listOf(4_000L, 6_000L), h.transactions.splitGroup(original.id).map { it.amountMinor })
            assertTrue(h.db.transactionDao().pendingChanges().any { it.transactionId == ids.last() && it.operation == "DELETE" })
            h.resplit(original.id, 10_000)
            assertEquals(1, h.transactions.splitGroup(original.id).size)
            assertEquals(1, h.db.transactionDao().all().size)
            assertFailsWith<IllegalArgumentException> { h.resplit(original.id, 4_000, 5_999) }
            assertEquals(10_000L, h.transactions.byId(original.id)!!.amountMinor)
        } finally { h.close() }
    }

    @Test fun linesShareStatusAndDeletionAndKeepTheirAmountsOutsideTheSplitEditor() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h, status = TransactionStatus.NEEDS_REVIEW)
            val ids = h.resplit(original.id, 6_000, 4_000)
            assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
            val anchor = h.transactions.byId(original.id)!!
            assertFailsWith<IllegalArgumentException> { h.transactions.upsert(anchor.copy(amountMinor = 6_001)) }
            h.transactions.upsert(anchor.copy(status = TransactionStatus.CONFIRMED))
            assertEquals(listOf(TransactionStatus.CONFIRMED), ids.map { h.transactions.byId(it)!!.status }.distinct())
            assertEquals(-10_000L, h.transactions.observeConfirmedNetMinor().first())
            h.transactions.delete(ids.last())
            assertTrue(ids.all { h.transactions.byId(it) == null })
            assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
        } finally { h.close() }
    }

    @Test fun deletingAndUndoingRestoresTheWholePurchase() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val ids = h.resplit(original.id, 6_000, 4_000)
            val group = h.transactions.splitGroup(original.id)
            val undo = h.transactions.deleteRecoverably(listOf(group.last()))
            assertTrue(ids.all { h.transactions.byId(it) == null })
            undo()
            assertEquals(group, h.transactions.splitGroup(original.id).map { it.copy(revision = group.first { row -> row.id == it.id }.revision) })
        } finally { h.close() }
    }

    @Test fun keepingTheAnchorOfARecapturedSplitConfirmsEveryLineAndLinesRefuseMissionTags() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = h.transactions.byId(h.transactions.upsert(source(h, status = TransactionStatus.NEEDS_REVIEW).copy(identifiers = reference)))!!
            val ids = h.resplit(original.id, 6_000, 4_000)
            val again = h.transactions.upsert(original.copy(id = 0, captureId = 26, amountMinor = 10_000))
            assertEquals(TransactionStatus.DUPLICATE, h.transactions.byId(again)!!.status)
            h.transactions.resolveDuplicates(original.id, setOf(original.id, again))
            assertEquals(listOf(TransactionStatus.CONFIRMED), ids.map { h.transactions.byId(it)!!.status }.distinct())
            assertNull(h.transactions.byId(again))
            assertFailsWith<IllegalArgumentException> { h.transactions.upsert(h.transactions.byId(ids.last())!!.copy(todoId = 1)) }
        } finally { h.close() }
    }

    @Test fun removingAMiddleLineKeepsAnotherLinesRefundAndTheAnchorTitleFollowsToEveryLine() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = source(h)
            val ids = h.resplit(original.id, 6_000, 2_000, 2_000)
            val credit = h.transactions.upsert(Transaction(title = "[TEST] Refund", amountMinor = 500, type = TransactionType.INCOME,
                status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1))
            h.transactions.linkPurchaseRefund(ids[2], credit, 500, 0)
            val group = h.transactions.splitGroup(original.id)
            // Dropping the unlinked middle line must not touch the refunded line, even though it moves up one position.
            h.transactions.allocate(group, listOf(line(group[0], 8_000, ids[0]), line(group[2], 2_000, ids[2])))
            assertNull(h.transactions.byId(ids[1]))
            assertEquals(listOf(8_000L, 2_000L), h.transactions.splitGroup(original.id).map { it.amountMinor })
            val anchor = h.transactions.byId(original.id)!!
            h.transactions.upsert(anchor.copy(title = "[TEST] Renamed"))
            assertEquals(listOf("[TEST] Renamed"), h.transactions.splitGroup(original.id).map { it.title }.distinct())
            val now = h.transactions.splitGroup(original.id)
            assertFailsWith<IllegalArgumentException> { h.transactions.allocate(now, listOf(line(now[0], 7_000, ids[0]), line(now[1], 3_000, ids[2]))) }
            assertFailsWith<IllegalArgumentException> { h.transactions.allocate(now, listOf(line(now[0], 8_000, ids[2]), line(now[1], 2_000, ids[0]))) }
        } finally { h.close() }
    }
}
