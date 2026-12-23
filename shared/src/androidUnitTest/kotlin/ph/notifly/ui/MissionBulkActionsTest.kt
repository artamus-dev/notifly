package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.datetime.*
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
class MissionBulkActionsTest {
    private val zone = TimeZone.UTC
    private fun mission() = Todo(title = "[TEST] purchases", period = TodoPeriod.DAILY, kind = TodoKind.SPEND_COUNT,
        targetCount = 5, minEachMinor = 100, accountId = 2,
        startedOn = Clock.System.now().toLocalDateTime(zone).date, createdAt = Clock.System.now())
    private fun row() = Transaction(title = "[TEST] purchase", amountMinor = 500, type = TransactionType.EXPENSE,
        status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Clock.System.now(),
        sourceApp = null, captureId = null, accountId = 1)
    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())

    @Test fun eligibleRowsOnlyAndConditionalUndo() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness(); val planner = DemoPlanner()
        val model = TransactionsModel(h.transactions, h.ledger, zone = zone, planner = planner)
        try {
            h.seed()
            h.db.ledgerDao().saveAccount(Account(2, "[TEST] second wallet", AccountType.WALLET))
            val id = planner.saveTodo(mission())
            val rows = listOf(row(), row().copy(type = TransactionType.INCOME), row().copy(todoId = 999),
                row().copy(occurredAt = InstantForTest.old), row().copy(amountMinor = 50), row().copy(accountId = 2), row())
                .map { h.transactions.upsert(it) }.map { h.transactions.byId(it)!! }
            val events = mutableListOf<UiEvent.Message>()
            val collector = launch(UnconfinedTestDispatcher()) { model.events.collect { events += it as UiEvent.Message } }
            model.addToMission(rows + rows.first(), id).join()
            assertEquals(listOf(id, null, 999L, null, null, null, id), rows.map { h.transactions.byId(it.id)!!.todoId })
            assertEquals("Added 2 transactions to [TEST] purchases · 5 unchanged", events.single().text)
            assertNull(events.single().undo)
            h.transactions.upsert(h.transactions.byId(rows.last().id)!!.copy(todoId = 888))
            events.single().onUndo!!()
            assertNull(h.transactions.byId(rows.first().id)!!.todoId)
            assertEquals(888L, h.transactions.byId(rows.last().id)!!.todoId)
            assertEquals(999L, h.transactions.byId(rows[2].id)!!.todoId)
            collector.cancel()
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun addingOneOrBothLinesOfASplitPurchaseTagsItWholeAndUndoes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness(); val planner = DemoPlanner()
        val model = TransactionsModel(h.transactions, h.ledger, zone = zone, planner = planner)
        try {
            h.seed()
            val id = planner.saveTodo(mission().copy(accountId = 2, minEachMinor = 450))
            val original = h.transactions.byId(h.transactions.upsert(row()))!!
            h.transactions.allocate(listOf(original), listOf(
                SplitLine(300, original.category, original.categoryId, "", original.id), SplitLine(200, original.category, original.categoryId, "")))
            val lines = h.transactions.splitGroup(original.id)
            val events = mutableListOf<UiEvent.Message>()
            val collector = launch(UnconfinedTestDispatcher()) { model.events.collect { events += it as UiEvent.Message } }
            suspend fun tags() = h.transactions.splitGroup(original.id).map { it.todoId }
            for (selection in listOf(lines.takeLast(1), lines)) {
                model.addToMission(h.transactions.splitGroup(original.id).filter { row -> selection.any { it.id == row.id } }, id).join()
                assertEquals(listOf<Long?>(id, id), tags())
                assertEquals("Added ${selection.size} transaction${if (selection.size == 1) "" else "s"} to [TEST] purchases", events.last().text)
                events.last().onUndo!!()
                assertEquals(listOf<Long?>(null, null), tags())
            }
            collector.cancel()
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun removalIncludesDanglingTagsAndUndoPreservesLaterAssignments() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness(); val model = TransactionsModel(h.transactions, h.ledger)
        try {
            h.seed()
            val rows = listOf(row().copy(todoId = 123), row().copy(todoId = 999), row())
                .map { h.transactions.upsert(it) }.map { h.transactions.byId(it)!! }
            val events = mutableListOf<UiEvent.Message>()
            val collector = launch(UnconfinedTestDispatcher()) { model.events.collect { events += it as UiEvent.Message } }
            model.removeFromMission(rows).join()
            assertTrue(rows.all { h.transactions.byId(it.id)!!.todoId == null })
            assertEquals("2 transactions removed from their missions", events.single().text)
            h.transactions.upsert(h.transactions.byId(rows[1].id)!!.copy(todoId = 456))
            events.single().onUndo!!()
            assertEquals(listOf(123L, 456L, null), rows.map { h.transactions.byId(it.id)!!.todoId })
            collector.cancel()
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun failedWriteRollsBackAndMissingOrEndedMissionWritesNothing() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness(); val planner = DemoPlanner()
        var writes = 0
        val failing = object : TransactionRepository by h.transactions {
            override suspend fun upsert(transaction: Transaction): Long {
                check(++writes != 2) { "[TEST] failure" }
                return h.transactions.upsert(transaction)
            }
        }
        val model = TransactionsModel(failing, h.ledger, zone = zone, planner = planner)
        try {
            h.seed()
            h.db.ledgerDao().saveAccount(Account(2, "[TEST] second wallet", AccountType.WALLET))
            val id = planner.saveTodo(mission())
            val rows = (1..3).map { h.transactions.upsert(row()) }.map { h.transactions.byId(it)!! }
            var done = false
            model.addToMission(rows, id) { done = true }.join()
            assertFalse(done); assertFalse(model.batchBusy.value)
            assertTrue(rows.all { h.transactions.byId(it.id)!!.todoId == null })
            val before = writes
            val events = mutableListOf<UiEvent.Message>()
            val collector = launch(UnconfinedTestDispatcher()) { model.events.collect { events += it as UiEvent.Message } }
            model.addToMission(rows, Long.MAX_VALUE).join()
            val ended = planner.saveTodo(mission().copy(repeats = false, startedOn = LocalDate(2000, 1, 1)))
            model.addToMission(rows, ended).join()
            assertEquals(listOf("This mission no longer exists.", "This mission has ended. Choose another mission."), events.map { it.text })
            collector.cancel()
            assertEquals(before, writes); assertFalse(model.batchBusy.value)
            assertTrue(rows.all { h.transactions.byId(it.id)!!.todoId == null })
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    private object InstantForTest { val old = kotlin.time.Instant.parse("2000-01-01T12:00:00Z") }
}
