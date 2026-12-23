package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.savedstate.savedState
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReviewCorrectionsTest {
    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())

    private fun row(id: Long = 0, amount: Long = 10_001, currency: String = "PHP", type: TransactionType = TransactionType.EXPENSE,
        status: TransactionStatus = TransactionStatus.NEEDS_REVIEW) = Transaction(id = id, title = "[TEST] review", amountMinor = amount,
        currency = currency, type = type, status = status, category = "Other", occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1)

    @Test fun summarySeparatesCurrenciesDirectionsAndExclusionsWithoutOverflow() {
        val rows = listOf(row(1), row(2, 202, type = TransactionType.INCOME), row(3, 303, "USD"),
            row(4, status = TransactionStatus.DUPLICATE), row(5, status = TransactionStatus.CONFIRMED))
        val summary = reviewBatch(rows + rows.first(), setOf(4))
        assertEquals(listOf(1L, 2L, 3L), summary.eligible.map { it.id })
        assertEquals(1, summary.duplicates)
        assertEquals(1, summary.skipped)
        assertEquals(10_001, summary.totals.single { it.currency == "PHP" && it.type == TransactionType.EXPENSE }.minor)
        assertEquals(202, summary.totals.single { it.type == TransactionType.INCOME }.minor)
        assertEquals(303, summary.totals.single { it.currency == "USD" }.minor)
        assertNull(reviewBatch(listOf(row(1, Long.MAX_VALUE), row(2, 1)), emptySet()).totals.single().minor)
        assertTrue(reviewBatch(emptyList(), emptySet()).totals.isEmpty())
    }

    @Test fun duplicateSignalsIncludeCapturedDraftsAndBothSidesOfEachReferenceMatch() {
        val reference = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] ref"))
        val first = row(1).copy(identifiers = reference)
        val second = row(-1).copy(identifiers = reference)
        assertEquals(setOf(1L, -1L), reviewDuplicateIds(listOf(first, second, row(3))))
        assertFalse(first.inlineEligible(setOf(1)))
        assertFalse(row(2, type = TransactionType.TRANSFER).inlineEligible(emptySet()))
        assertFalse(row(2).copy(title = "").inlineEligible(emptySet()))
    }

    @Test fun discardingACapturedDraftNeverDeletesATransactionWithTheSameNumericId() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger)
        try {
            h.seed()
            val transactionId = h.transactions.upsert(row())
            val draftId = h.draft()
            assertEquals(transactionId, draftId)
            val draft = h.ledger.observeDrafts().first().single()
            val message = async(start = CoroutineStart.UNDISPATCHED) { model.events.first { it is UiEvent.Message } as UiEvent.Message }
            model.delete(draft.reviewRow()).join()
            assertTrue(h.ledger.observeDrafts().first().isEmpty())
            assertNotNull(h.transactions.byId(transactionId))
            message.await().onUndo!!()
            assertEquals(draft, h.ledger.observeDrafts().first().single())
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun changedAmountsRequireAFreshBatchPreviewBeforeConfirmation() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger)
        try {
            h.seed()
            val id = h.transactions.upsert(row())
            val preview = h.transactions.byId(id)!!
            h.transactions.upsert(preview.copy(amountMinor = 20_002))
            var done = false
            model.confirmAll(listOf(preview)) { done = true }.join()
            assertFalse(done)
            assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(id)!!.status)
            model.confirmAll(listOf(h.transactions.byId(id)!!)) { done = true }.join()
            assertTrue(done)
            assertEquals(20_002, h.transactions.byId(id)!!.amountMinor)
            assertEquals(TransactionStatus.CONFIRMED, h.transactions.byId(id)!!.status)
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }


    private fun test(block: suspend TestScope.(LedgerHarness, TransactionsModel) -> Unit) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger, initialFilters = TransactionFilters(needsReview = true),
            computeDispatcher = UnconfinedTestDispatcher(testScheduler))
        try {
            h.seed()
            h.db.ledgerDao().saveAccount(Account(2, "[TEST] bank", AccountType.BANK))
            block(h, model)
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    /** Runs [action] and returns the message it emitted. */
    private suspend fun TestScope.said(model: TransactionsModel, action: suspend () -> Job): UiEvent.Message {
        val message = async(start = CoroutineStart.UNDISPATCHED) { model.events.first { it is UiEvent.Message } as UiEvent.Message }
        action().join()
        return withContext(Dispatchers.Default) { withTimeout(15_000) { message.await() } }
    }

    private suspend fun LedgerHarness.saved(change: Transaction = row()): Transaction = transactions.byId(transactions.upsert(change))!!
    /** The stored row without its save counter, which every write bumps. */
    private suspend fun LedgerHarness.row(id: Long) = transactions.byId(id)!!.copy(revision = 0)
    private suspend fun LedgerHarness.draftRow() = ledger.observeDrafts().first().single().reviewRow()
    private suspend fun LedgerHarness.expense(name: String) =
        ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name == name }
    private suspend fun LedgerHarness.otherExpense() =
        ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name != "Other" }
    private suspend fun LedgerHarness.balances() =
        transactions.observeConfirmedNetMinor().first() to ledger.observeAccounts().first().map { it.balanceMinor }

    @Test fun pickingAnAccountKeepsTheRowInReviewAndUndoRestoresIt() = test { h, model ->
        val original = h.saved()
        val balances = h.balances()
        val message = said(model) { model.correct(original, accountId = 2) }
        assertEquals(original.copy(accountId = 2), h.row(original.id))
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(original.id)!!.status)
        assertEquals(balances, h.balances())
        assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
        message.onUndo!!()
        assertEquals(original, h.row(original.id))
    }

    @Test fun pickingACategoryKeepsTheRowInReviewAndUndoRestoresIt() = test { h, model ->
        val original = h.saved()
        val category = h.otherExpense()
        val message = said(model) { model.correct(original, categoryId = category.id) }
        val changed = h.transactions.byId(original.id)!!
        assertEquals(category.id, changed.categoryId)
        assertEquals(category.name, changed.category)
        assertEquals(TransactionStatus.NEEDS_REVIEW, changed.status)
        message.onUndo!!()
        assertEquals(original, h.row(original.id))
    }

    @Test fun undoPutsBackAnAccountThatIsArchived() = test { h, model ->
        val original = h.saved(row().copy(accountId = 2))
        h.db.ledgerDao().saveAccount(Account(2, "[TEST] bank", AccountType.BANK, archived = true))
        val message = said(model) { model.correct(original, accountId = 1) }
        assertEquals(1, h.transactions.byId(original.id)!!.accountId)
        message.onUndo!!()
        assertEquals(original, h.row(original.id))
    }

    @Test fun answeringADraftCreatesOneReviewRowAndUndoBringsTheDraftBack() = test { h, model ->
        h.draft()
        val draft = h.ledger.observeDrafts().first().single()
        val balances = h.balances()
        val message = said(model) { model.correct(draft.reviewRow(), accountId = 2) }
        val created = h.transactions.observeAll().first().single()
        assertEquals(TransactionStatus.NEEDS_REVIEW, created.status)
        assertEquals(2, created.accountId)
        assertEquals(draft.amountMinor, created.amountMinor)
        assertTrue(h.ledger.observeDrafts().first().isEmpty())
        assertEquals(balances, h.balances())
        message.onUndo!!()
        assertEquals(draft, h.ledger.observeDrafts().first().single())
        assertTrue(h.transactions.observeAll().first().isEmpty())
    }

    @Test fun undoIsRefusedOnceTheRowChangedAgain() = test { h, model ->
        h.draft()
        val message = said(model) { model.correct(h.draftRow(), accountId = 2) }
        val created = h.transactions.observeAll().first().single()
        h.transactions.upsert(created.copy(amountMinor = created.amountMinor + 1))
        assertFailsWith<IllegalArgumentException> { message.onUndo!!() }
        assertEquals(created.amountMinor + 1, h.transactions.observeAll().first().single().amountMinor)
        assertTrue(h.ledger.observeDrafts().first().isEmpty())
    }

    @Test fun confirmingStraightAfterACorrectionWorksAndBothUndo() = test { h, model ->
        val original = h.saved()
        val correction = said(model) { model.correct(original, accountId = 2) }
        val confirmed = said(model) { model.confirm(h.transactions.byId(original.id)!!) }
        assertEquals(TransactionStatus.CONFIRMED, h.transactions.byId(original.id)!!.status)
        h.transactions.upsert(confirmed.undo!!)
        correction.onUndo!!()
        assertEquals(original, h.row(original.id))
    }

    @Test fun staleRowArchivedAccountAndDuplicateReferenceAreRefused() = test { h, model ->
        val shown = h.saved()
        val changed = h.saved(shown.copy(amountMinor = 20_002))
        var message = said(model) { model.correct(shown, accountId = 2) }
        assertNull(message.onUndo)
        assertEquals(changed, h.transactions.byId(shown.id))

        h.db.ledgerDao().saveAccount(Account(2, "[TEST] bank", AccountType.BANK, archived = true))
        message = said(model) { model.correct(changed, accountId = 2) }
        assertNull(message.onUndo)
        assertEquals(changed, h.transactions.byId(shown.id))

        val reference = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] duplicate"))
        h.draft()
        val draft = h.ledger.observeDrafts().first().single().copy(identifiers = reference)
        h.ledger.deleteDraft(draft.id)
        h.ledger.restoreDraft(draft)
        h.saved(row(amount = draft.amountMinor).copy(identifiers = reference))
        message = said(model) { model.correct(draft.reviewRow(), accountId = 1) }
        assertNull(message.onUndo)
        assertEquals(draft, h.ledger.observeDrafts().first().single())
        assertEquals(2, h.transactions.observeAll().first().size)
    }

    @Test fun aSecondTapNeitherLosesNorDuplicatesTheRow() = test { h, model ->
        h.draft()
        val shown = h.draftRow()
        val first = model.correct(shown, accountId = 2)
        val second = model.correct(shown, accountId = 1)
        first.join(); second.join()
        model.correct(shown, accountId = 1).join()
        assertEquals(2, h.transactions.observeAll().first().single().accountId)
        assertTrue(h.ledger.observeDrafts().first().isEmpty())
        assertFalse(model.batchBusy.value)
    }

    @Test fun aFailedSaveLeavesTheDraftAndSaysSo() = test { h, _ ->
        val failing = object : TransactionRepository by h.transactions {
            override suspend fun upsert(transaction: Transaction): Long { h.transactions.upsert(transaction); error("[TEST] write failed") }
        }
        val model = TransactionsModel(failing, h.ledger)
        try {
            h.draft()
            val message = said(model) { model.correct(h.draftRow(), accountId = 2) }
            assertNull(message.onUndo)
            assertTrue(message.text.startsWith("Couldn't save"), message.text)
            assertTrue(h.transactions.observeAll().first().isEmpty())
            assertEquals(1, h.ledger.observeDrafts().first().size)
            assertFalse(model.batchBusy.value)
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun groupsKeepDateOrderAndConfirmAllTakesOnlyReadyRows() = test { h, model ->
        val reference = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] pair"))
        val start = Clock.System.now()
        fun at(seconds: Int, change: Transaction) = change.copy(title = "[TEST] $seconds", occurredAt = start - seconds.seconds)
        val ready = h.saved(at(1, row()))
        val unavailable = h.saved(at(2, row().copy(accountId = 2)))
        val twin = h.saved(at(3, row().copy(identifiers = reference)))
        val other = h.saved(at(4, row().copy(identifiers = reference)))
        val older = h.saved(at(5, row()))
        h.draft()
        h.db.ledgerDao().saveAccount(Account(2, "[TEST] bank", AccountType.BANK, archived = true))
        val state = withContext(Dispatchers.Default) { withTimeout(15_000) { model.state.first { it.rows.size == 6 } } }
        val groups = reviewGroups(state.rows, state.accountIssueIds, state.duplicateIds)
        val draftId = -h.ledger.observeDrafts().first().single().id
        assertEquals(listOf(draftId, unavailable.id, twin.id, other.id), groups.answer.map { it.id }.sortedBy { id -> state.rows.indexOfFirst { it.id == id } })
        assertEquals(state.rows.filter { it in groups.answer }, groups.answer)
        assertEquals(listOf(ready.id, older.id), groups.ready.map { it.id })
        val batch = reviewBatch(groups.ready, state.duplicateIds)
        assertEquals(2, batch.eligible.size)
        model.confirmAll(batch.eligible).join()
        val after = h.transactions.observeAll().first()
        assertEquals(setOf(ready.id, older.id), after.filter { it.status == TransactionStatus.CONFIRMED }.map { it.id }.toSet())
    }

    @Test fun draftSuggestionsComeFromHistoryThenLinkedAppsAndNeverGuessWithoutEither() {
        val wallet = Account(1, "Wallet", AccountType.WALLET)
        val bank = Account(2, "Bank", AccountType.BANK, linkedApps = setOf("app"))
        val card = Account(3, "Card", AccountType.CARD, linkedApps = setOf("app"))
        val spare = Account(4, "Spare", AccountType.BANK, linkedApps = setOf("app"))
        val archived = Account(5, "Archived", AccountType.BANK, linkedApps = setOf("app"), archived = true)
        val draft = CapturedDraft(1, title = "[TEST] shop", amountMinor = 100, type = TransactionType.EXPENSE, inbound = false,
            occurredAt = Clock.System.now(), sourceApp = "app")
        val past = row(9, status = TransactionStatus.CONFIRMED).copy(title = "[TEST] shop", sourceApp = "app", accountId = 1)
        assertEquals(listOf(1L), draftAccountSuggestions(draft, listOf(wallet, bank), listOf(past)))
        assertEquals(listOf(2L, 3L), draftAccountSuggestions(draft, listOf(wallet, spare, card, bank, archived), emptyList()))
        assertEquals(listOf(2L), draftAccountSuggestions(draft.copy(accountHint = "1234"), listOf(wallet, bank), listOf(past)))
        assertEquals(emptyList(), draftAccountSuggestions(draft.copy(sourceApp = "unknown"), listOf(wallet, bank), listOf(past)))
    }

    @Test fun savedStateFromTheOldFiltersAndInlineFormStillLoads() = test { h, _ ->
        val saved = SavedStateHandle()
        saved["review-filter"] = "ACCOUNTS"
        saved["review-correction"] = savedState { putLong("id", -1); putString("amount", "1.00"); putString("baselineAmount", "1.00") }
        val model = TransactionsModel(h.transactions, h.ledger, initialFilters = TransactionFilters(needsReview = true), savedState = saved)
        try {
            h.draft()
            withContext(Dispatchers.Default) { withTimeout(15_000) { model.state.first { it.rows.size == 1 } } }
            assertTrue(saved.keys().isEmpty())
        } finally { model.viewModelScope.cancel() }
    }
}
