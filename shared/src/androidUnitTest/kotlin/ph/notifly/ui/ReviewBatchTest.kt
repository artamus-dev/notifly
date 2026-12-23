package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.toEntity
import ph.notifly.data.repository.PlannerRepositoryImpl
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.*
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReviewBatchTest {
    private val models = mutableListOf<ScreenModel>()
    private fun <T : ScreenModel> track(model: T) = model.also { models += it }
    private fun check(block: suspend TestScope.(LedgerHarness) -> Unit) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build())
        try {
            h.seed()
            h.ledger.saveAccount(Account(2, "[TEST] Second", AccountType.WALLET))
            block(h)
        } finally { models.forEach { it.viewModelScope.cancel() }; h.close(); Dispatchers.resetMain() }
    }
    private fun prefs() = AppPreferences(object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    })
    private suspend fun transaction(h: LedgerHarness, title: String = "[TEST] Expense"): Transaction {
        val id = h.transactions.upsert(Transaction(title = title, amountMinor = 10_000, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Clock.System.now(),
            sourceApp = null, captureId = null, accountId = 1))
        return h.transactions.byId(id)!!
    }
    private suspend fun bill(h: LedgerHarness, name: String, status: TransactionStatus = TransactionStatus.NEEDS_REVIEW): Bill {
        val now = Clock.System.now()
        val id = h.bills.save(Bill(name = name, amountMinor = 10_000, accountId = 1,
            startsOn = now.toLocalDateTime(TimeZone.currentSystemDefault()).date,
            repeat = BillRepeat.MONTHLY, status = status, createdAt = now))
        return h.bills.observeBills().first().single { it.id == id }
    }

    @Test fun accountAssignmentKeepsReviewStatusAndRejectsStaleSelection() = check { h ->
        val first = transaction(h)
        val second = transaction(h, "[TEST] Second")
        val model = track(TransactionsModel(h.transactions, h.ledger))
        model.changeAccount(listOf(first, second), 2).join()
        assertEquals(listOf(2L, 2L), h.transactions.observeAll().first().map { it.accountId })
        assertTrue(h.transactions.observeAll().first().all { it.status == TransactionStatus.NEEDS_REVIEW })
        assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
        h.transactions.delete(second.id)
        var done = false
        model.changeAccount(listOf(first, second), 1) { done = true }.join()
        assertFalse(done)
        assertEquals(2L, h.transactions.byId(first.id)!!.accountId)
        model.confirmAll(listOf(first, second)).join()
        assertNull(h.transactions.byId(second.id))
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(first.id)!!.status)
    }

    @Test fun assignmentFailureRollsBackAndRepeatedTapIsIgnored() = check { h ->
        val rows = listOf(transaction(h), transaction(h, "[TEST] Second"))
        var writes = 0
        val failing = object : TransactionRepository by h.transactions {
            override suspend fun upsert(transaction: Transaction): Long {
                check(++writes != 2) { "[TEST] second write failed" }
                return h.transactions.upsert(transaction)
            }
        }
        val failedModel = track(TransactionsModel(failing, h.ledger))
        var done = 0
        failedModel.changeAccount(rows, 2) { done++ }.join()
        assertEquals(0, done)
        assertTrue(h.transactions.observeAll().first().all { it.accountId == 1L })
        val gate = CompletableDeferred<Unit>()
        val waiting = object : TransactionRepository by h.transactions {
            override suspend fun <T> atomically(block: suspend () -> T): T { gate.await(); return h.transactions.atomically(block) }
        }
        val model = track(TransactionsModel(waiting, h.ledger))
        val first = model.changeAccount(rows, 2) { done++ }
        val second = model.changeAccount(rows, 2) { done++ }
        assertTrue(model.batchBusy.value)
        gate.complete(Unit)
        first.join(); second.join()
        assertEquals(1, done)
        assertFalse(model.batchBusy.value)
    }

    @Test fun draftAssignmentSkipsTransfersAndFailureRestoresConsumedDrafts() = check { h ->
        val first = h.draft()
        val second = h.draft()
        val transfer = h.db.ledgerDao().insertDraft(h.db.ledgerDao().draft(first)!!.copy(id = 0, type = "TRANSFER", toAccountId = 2))
        var writes = 0
        val failing = object : LedgerRepository by h.ledger {
            override suspend fun confirmDraft(id: Long, transaction: Transaction): Long {
                check(++writes != 2) { "[TEST] failed confirmation" }
                return h.ledger.confirmDraft(id, transaction)
            }
        }
        val model = track(LedgerSettingsModel(failing, h.apps, h.transactions))
        var done = false
        model.reviewDrafts(setOf(first, second), 2) { done = true }.join()
        assertFalse(done)
        assertEquals(3, h.ledger.observeDrafts().first().size)
        assertTrue(h.transactions.observeAll().first().isEmpty())
        val success = track(LedgerSettingsModel(h.ledger, h.apps, h.transactions))
        success.reviewDrafts(setOf(first, second, transfer), 2).join()
        assertEquals(listOf(transfer), h.ledger.observeDrafts().first().map { it.id })
        assertEquals(2, h.transactions.observeAll().first().size)
        assertTrue(h.transactions.observeAll().first().all { it.accountId == 2L && it.status == TransactionStatus.CONFIRMED })
        success.reviewDrafts(setOf(transfer)).join()
        assertTrue(h.ledger.observeDrafts().first().isEmpty())
    }

    @Test fun billReviewAssignmentKeepsReviewAndDeletionFailureRollsBack() = check { h ->
        val first = bill(h, "[TEST] First")
        val second = bill(h, "[TEST] Second")
        val model = track(BillsModel(h.bills, h.transactions, h.ledger, prefs()))
        model.reviewBills(setOf(first.id, second.id), BillReviewAction.ACCOUNT, 2).join()
        assertTrue(h.bills.observeBills().first().all { it.accountId == 2L && it.status == TransactionStatus.NEEDS_REVIEW })
        var deletes = 0
        val failing = object : BillRepository by h.bills {
            override suspend fun delete(id: Long) { check(++deletes != 2) { "[TEST] failed delete" }; h.bills.delete(id) }
        }
        val failed = track(BillsModel(failing, h.transactions, h.ledger, prefs()))
        var done = false
        failed.reviewBills(setOf(first.id, second.id), BillReviewAction.DELETE) { done = true }.join()
        assertFalse(done)
        assertEquals(2, h.bills.observeBills().first().size)
        model.reviewBills(setOf(first.id, second.id), BillReviewAction.CONFIRM).join()
        assertTrue(h.bills.observeBills().first().all { it.status == TransactionStatus.CONFIRMED })
        assertTrue(h.bills.observePayments().first().isEmpty())
        assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
        done = false
        model.reviewBills(setOf(first.id), BillReviewAction.DELETE) { done = true }.join()
        assertFalse(done) // No longer in the visible review scope.
    }

    @Test fun bulkDraftAndBillDismissalsCanBeUndone() = check { h ->
        h.draft(); h.draft()
        bill(h, "[TEST] First"); bill(h, "[TEST] Second")
        val drafts = h.ledger.observeDrafts().first()
        val bills = h.bills.observeBills().first()
        suspend fun undoOf(model: ScreenModel, act: suspend () -> Unit) = coroutineScope {
            val message = async(start = CoroutineStart.UNDISPATCHED) { model.events.first { it is UiEvent.Message } as UiEvent.Message }
            act()
            message.await().onUndo!!
        }
        val ledgerModel = track(LedgerSettingsModel(h.ledger, h.apps, h.transactions))
        val undoDrafts = undoOf(ledgerModel) { ledgerModel.reviewDrafts(drafts.map { it.id }.toSet()).join() }
        assertTrue(h.ledger.observeDrafts().first().isEmpty())
        undoDrafts()
        assertEquals(drafts, h.ledger.observeDrafts().first())
        val billsModel = track(BillsModel(h.bills, h.transactions, h.ledger, prefs()))
        val undoBills = undoOf(billsModel) { billsModel.reviewBills(bills.map { it.id }.toSet(), BillReviewAction.DELETE).join() }
        assertTrue(h.bills.observeBills().first().isEmpty())
        undoBills()
        assertEquals(bills, h.bills.observeBills().first())
    }

    @Test fun deletingAGoalTwiceKeepsOneUndoWithItsSetAsides() = check { h ->
        val goals = DemoGoals()
        val entries = goals.observeEntries().first()
        val goal = goals.observeGoals().first().first { g -> entries.any { it.goalId == g.id } }
        val model = track(GoalsModel(goals, h.ledger, prefs()))
        val messages = mutableListOf<UiEvent.Message>()
        val collect = launch(start = CoroutineStart.UNDISPATCHED) { model.events.filterIsInstance<UiEvent.Message>().toList(messages) }
        model.delete(goal).join()
        model.delete(goal).join()
        testScheduler.advanceUntilIdle()
        messages.single().onUndo!!()
        assertEquals(entries.filter { it.goalId == goal.id }.sumOf { it.amountMinor },
            goals.observeEntries().first().filter { it.goalId == goal.id }.sumOf { it.amountMinor })
        collect.cancel()
    }

    @Test fun overlappingGoalDeletesFromTwoScreensKeepOneUndoWithItsSetAsides() = check { h ->
        val gate = CompletableDeferred<Unit>()
        val stored = DemoGoals()
        val slow = object : GoalRepository by stored {
            override suspend fun delete(id: Long) { gate.await(); stored.delete(id) }
        }
        val entries = stored.observeEntries().first()
        val goal = stored.observeGoals().first().first { g -> entries.any { it.goalId == g.id } }
        val models = List(2) { track(GoalsModel(slow, h.ledger, prefs())) }
        val messages = mutableListOf<UiEvent.Message>()
        val collects = models.map { m -> launch(start = CoroutineStart.UNDISPATCHED) { m.events.filterIsInstance<UiEvent.Message>().toList(messages) } }
        val deletes = models.map { it.delete(goal) }
        testScheduler.advanceUntilIdle()
        gate.complete(Unit)
        deletes.joinAll()
        testScheduler.advanceUntilIdle()
        messages.single().onUndo!!()
        assertEquals(entries.filter { it.goalId == goal.id }.sumOf { it.amountMinor },
            stored.observeEntries().first().filter { it.goalId == goal.id }.sumOf { it.amountMinor })
        collects.forEach { it.cancel() }
    }

    @Test fun undoingADeleteRestoresTheBillPaymentAndMissionExclusionFromTheListAndTheEditor() = check { h ->
        val planner = PlannerRepositoryImpl(h.db.plannerDao())
        val todoId = planner.saveTodo(Todo(title = "[TEST] Coffee", period = TodoPeriod.MONTHLY, kind = TodoKind.SPEND_COUNT, targetCount = 5, startedOn = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date,
            createdAt = Clock.System.now()))
        val row = transaction(h).copy(status = TransactionStatus.CONFIRMED).also { h.transactions.upsert(it) }
        val due = bill(h, "[TEST] Rent", TransactionStatus.CONFIRMED)
        assertTrue(h.bills.settle(due.id, due.nextDue!!, row.id) > 0)
        h.transactions.setMissionExcluded(todoId, row.id, true)
        val paidBill = h.bills.byId(due.id)
        val list = track(TransactionsModel(h.transactions, h.ledger, h.bills))
        val editor = track(h.editor(row.id))
        for ((model, delete) in listOf(list to { list.delete(row) }, editor to { editor.delete() })) {
            val messages = mutableListOf<UiEvent.Message>()
            val collect = launch(start = CoroutineStart.UNDISPATCHED) { model.events.filterIsInstance<UiEvent.Message>().toList(messages) }
            delete().join()
            testScheduler.advanceUntilIdle()
            assertTrue(h.bills.observePayments().first().isEmpty())
            assertTrue(h.transactions.observeMissionExclusions().first().isEmpty())
            val stack = UndoStack().apply { push(messages.single(), "transactions") }
            assertNull(stack.undo { h.transactions.upsert(it) })
            assertEquals(row.id, h.bills.observePayments().first().single().transactionId)
            assertEquals(paidBill, h.bills.byId(due.id))
            assertEquals(listOf(MissionTransactionExclusion(todoId, row.id)), h.transactions.observeMissionExclusions().first())
            collect.cancel()
        }
    }

    @Test fun aRepeatedDraftDiscardOffersOneUndo() = check { h ->
        val id = h.draft()
        val gate = CompletableDeferred<Unit>()
        val slow = object : LedgerRepository by h.ledger {
            override suspend fun deleteDraft(id: Long) { gate.await(); h.ledger.deleteDraft(id) }
        }
        val model = track(LedgerSettingsModel(slow, h.apps, h.transactions))
        val messages = mutableListOf<UiEvent.Message>()
        val collect = launch(start = CoroutineStart.UNDISPATCHED) { model.events.filterIsInstance<UiEvent.Message>().toList(messages) }
        val taps = List(2) { model.discardDraft(id) }
        gate.complete(Unit)
        taps.joinAll()
        testScheduler.advanceUntilIdle()
        messages.single().onUndo!!()
        assertEquals(id, h.ledger.observeDrafts().first().single().id)
        collect.cancel()
    }

    @Test fun choosingTheCategoryATransactionAlreadyHasIsReportedAsUnchanged() = check { h ->
        val category = h.ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && !it.archived }
        val row = transaction(h)
        val model = track(TransactionsModel(h.transactions, h.ledger))
        val messages = mutableListOf<UiEvent.Message>()
        val collect = launch(start = CoroutineStart.UNDISPATCHED) { model.events.filterIsInstance<UiEvent.Message>().toList(messages) }
        repeat(2) { model.changeCategory(listOf(row), category.id).join() }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(false, true), messages.map { it.unchanged })
        collect.cancel()
    }

    @Test fun billLinkRollbackAndExplicitConfirmation() = check { h ->
        val row = transaction(h).copy(identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] unique")))
        h.transactions.upsert(row)
        val due = bill(h, "[TEST] Bill", TransactionStatus.CONFIRMED)
        val failing = object : TransactionRepository by h.transactions {
            override suspend fun upsert(transaction: Transaction): Long = error("[TEST] failed save")
        }
        val failed = track(TransactionsModel(failing, h.ledger, h.bills))
        failed.assignBill(listOf(row), due.id, due.nextDue!!).join()
        assertTrue(h.bills.observePayments().first().isEmpty())
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(row.id)!!.status)
        val model = track(TransactionsModel(h.transactions, h.ledger, h.bills))
        model.assignBill(listOf(row), due.id, due.nextDue!!).join()
        assertEquals(row.id, h.bills.observePayments().first().single().transactionId)
        assertEquals(TransactionStatus.CONFIRMED, h.transactions.byId(row.id)!!.status)
    }

    @Test fun billAssignmentRejectsAnOccurrenceAdvancedAfterSelection() = check { h ->
        val row = transaction(h)
        val selected = bill(h, "[TEST] Weekly", TransactionStatus.CONFIRMED).copy(repeat = BillRepeat.WEEKLY)
        h.bills.save(selected)
        val due = selected.nextDue!!
        h.bills.settle(selected.id, due, null)
        val payments = h.bills.observePayments().first()
        val queue = h.db.transactionDao().pendingChanges()
        val model = track(TransactionsModel(h.transactions, h.ledger, h.bills))
        var done = false
        model.assignBill(listOf(row), selected.id, due) { done = true }.join()
        assertFalse(done)
        assertEquals(payments, h.bills.observePayments().first())
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(row.id)!!.status)
        assertEquals(queue, h.db.transactionDao().pendingChanges())
    }

    @Test fun referencedRowsCannotBypassReviewAndEmptySelectionsDoNothing() = check { h ->
        val original = transaction(h)
        h.transactions.upsert(original.copy(identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] reference"))))
        val other = transaction(h, "[TEST] matching reference")
        h.transactions.upsert(other.copy(identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] reference"))))
        val row = h.transactions.byId(original.id)!!
        val model = track(TransactionsModel(h.transactions, h.ledger, h.bills))
        model.confirmAll(listOf(row)).join()
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(row.id)!!.status)
        assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
        var done = false
        model.changeAccount(emptyList(), 2) { done = true }.join()
        model.assignBill(emptyList(), 1, kotlinx.datetime.LocalDate(2026, 11, 5)) { done = true }.join()
        val drafts = track(LedgerSettingsModel(h.ledger, h.apps, h.transactions))
        drafts.reviewDrafts(emptySet()) { done = true }.join()
        val bills = track(BillsModel(h.bills, h.transactions, h.ledger, prefs()))
        bills.reviewBills(emptySet(), BillReviewAction.DELETE) { done = true }.join()
        assertFalse(done)
    }

    @Test fun uniqueDraftReferenceIsAllowedButMatchingCaptureDoesNotConfirmAgain() = check { h ->
        val baseId = h.draft()
        val template = h.db.ledgerDao().draft(baseId)!!
        val encoded = Transaction(title = "[TEST] reference", amountMinor = template.amountMinor, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Clock.System.now(),
            sourceApp = null, captureId = null, accountId = 1,
            identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] unique draft"))).toEntity().identifiers
        val first = h.db.ledgerDao().insertDraft(template.copy(id = 0, identifiers = encoded))
        val model = track(LedgerSettingsModel(h.ledger, h.apps, h.transactions))
        model.reviewDrafts(setOf(first), 2).join()
        assertNull(h.db.ledgerDao().draft(first))
        assertEquals(1, h.transactions.observeAll().first().size)
        val matching = h.db.ledgerDao().insertDraft(template.copy(id = 0, identifiers = encoded))
        var done = false
        model.reviewDrafts(setOf(matching), 2) { done = true }.join()
        assertFalse(done)
        assertNotNull(h.db.ledgerDao().draft(matching))
        assertEquals(1, h.transactions.observeAll().first().size)
    }

    @Test fun unselectedMatchingDraftsBlockAssignment() = check { h ->
        val template = h.db.ledgerDao().draft(h.draft())!!
        fun reference(value: String) = Transaction(title = "[TEST] reference", amountMinor = template.amountMinor, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = Clock.System.now(), sourceApp = null,
            captureId = null, accountId = 1, identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, value))).toEntity().identifiers
        val selected = h.db.ledgerDao().insertDraft(template.copy(id = 0, identifiers = reference("[TEST] shared")))
        val unselected = h.db.ledgerDao().insertDraft(template.copy(id = 0, identifiers = reference(" [TEST] shared ")))
        val model = track(LedgerSettingsModel(h.ledger, h.apps, h.transactions))
        suspend fun assertRejected() {
            var done = false
            model.reviewDrafts(setOf(selected), 2) { done = true }.join()
            assertFalse(done)
            assertFalse(model.busy.value)
            assertNotNull(h.db.ledgerDao().draft(selected))
            assertTrue(h.transactions.observeAll().first().isEmpty())
            assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
        }
        assertRejected()
        h.ledger.deleteDraft(unselected)
        h.db.ledgerDao().insertDraft(template.copy(id = 0, type = "TRANSFER", toAccountId = 2, identifiers = reference("[TEST] shared")))
        assertRejected()
        h.ledger.observeDrafts().first().filter { it.type == TransactionType.TRANSFER }.forEach { h.ledger.deleteDraft(it.id) }
        h.db.ledgerDao().insertDraft(template.copy(id = 0, identifiers = reference("[TEST] Shared")))
        model.reviewDrafts(setOf(selected), 2).join()
        assertNull(h.db.ledgerDao().draft(selected))
        assertEquals(1, h.transactions.observeAll().first().size)
    }
}
