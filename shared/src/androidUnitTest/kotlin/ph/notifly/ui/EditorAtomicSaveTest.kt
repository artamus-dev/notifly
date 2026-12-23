package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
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
import ph.notifly.data.local.*
import ph.notifly.data.repository.*
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.DebtRepository
import kotlin.test.*
import kotlin.time.Clock

/** Cancels the model and waits for its background work, which would otherwise race [Dispatchers.resetMain]. */
internal suspend fun ScreenModel.stop() = viewModelScope.coroutineContext.job.cancelAndJoin()

internal class LedgerHarness(val db: AppDatabase) {
    private val store = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    }
    val preferences = AppPreferences(store)
    val ledger = LedgerRepositoryImpl(db.ledgerDao(), preferences)
    val transactions = TransactionRepositoryImpl(db.transactionDao(), ledger, db.billDao(), db)
    val bills = BillRepositoryImpl(db.billDao())
    val debts = DebtRepositoryImpl(db.debtDao())
    val apps = AllowListRepositoryImpl(db.allowedAppDao())
    val editors = mutableListOf<EditorModel>()

    suspend fun editor(id: Long = 0, draftId: Long? = null, billId: Long? = null, billDueOn: LocalDate? = null,
                       debts: DebtRepository = this.debts) =
        EditorModel(transactions, id, ledger = ledger, apps = apps, draftId = draftId, bills = bills, billId = billId,
            billDueOn = billDueOn, debts = debts, categoryPreferences = preferences).also { editors += it; it.awaitReady() }

    suspend fun EditorModel.awaitReady() = withContext(Dispatchers.Default) { withTimeout(15_000) { state.first { it.ready && it.loaded } } }
    suspend fun EditorModel.saveAndAwait(): EditorState {
        save()
        return withContext(Dispatchers.Default) { withTimeout(15_000) { state.first { !it.saving } } }
    }

    suspend fun seed() {
        db.ledgerDao().saveAccount(Account(1, "Maya", AccountType.WALLET))
        db.ledgerDao().seedCategories()
    }
    suspend fun debt(name: String) = db.debtDao().save(DebtEntity(name = name, counterparty = "", direction = DebtDirection.I_OWE.name,
        kind = DebtKind.OPEN.name, principalMinor = 1_000_000, totalPayableMinor = 1_000_000, paidBeforeMinor = 0, installmentMinor = null,
        installmentCount = null, repeats = null, firstDueDay = null, disbursementTransactionId = null, note = "",
        paidOffAtMillis = null, remindedForDay = null, createdAtMillis = 0))
    suspend fun draft() = db.ledgerDao().insertDraft(CapturedDraftEntity(captureId = null, title = "[TEST] draft", amountMinor = 5_000,
        type = "EXPENSE", inbound = false, occurredAtMillis = Clock.System.now().toEpochMilliseconds(), sourceApp = "GCash",
        accountId = 1, toAccountId = null, accountHint = null))
    fun close() { editors.forEach { it.viewModelScope.cancel() }; db.close() }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EditorAtomicSaveTest {
    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())

    private fun failingLink(real: DebtRepository) = object : DebtRepository by real {
        override suspend fun link(debtId: Long, transactionId: Long, creditedMinor: Long?): Long = throw IllegalStateException("link failed")
    }

    @Test fun savingAnEditDropsEarlierUndo() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val id = h.transactions.upsert(Transaction(title = "[TEST] coffee", amountMinor = 1_250, type = TransactionType.EXPENSE,
                status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1))
            val editor = h.editor(id)
            val events = mutableListOf<UiEvent>()
            val collect = launch(UnconfinedTestDispatcher(testScheduler)) { editor.events.collect { events += it } }
            editor.edit(title = "[TEST] lunch")
            h.run { editor.saveAndAwait() }
            collect.cancel()
            assertEquals("[TEST] lunch", h.transactions.byId(id)?.title)
            // Before Navigate, because leaving the side pane stops anyone listening.
            assertEquals(listOf(UiEvent.Changed, UiEvent.Navigate("transactions")), events)
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun newEditorsKeepSavedManualEntryFavoritesAndRecentValues() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val favorite = ManualEntryFavorite("favorite-1", "[TEST] coffee", "[TEST] coffee", 1_250,
                TransactionType.EXPENSE, "Other", null, 1, null)
            val recent = RecentManualEntry("[TEST] coffee", 1_250, TransactionType.EXPENSE, "Other", null, 1, null)
            h.preferences.saveManualEntryFavorite(favorite)
            h.preferences.rememberManualEntry(recent)

            val firstEditor = h.editor()
            assertEquals(listOf(favorite), firstEditor.state.value.manualEntryFavorites)
            assertEquals(listOf(recent), firstEditor.state.value.recentManualEntries)

            val nextEditor = h.editor()
            assertEquals(listOf(favorite), nextEditor.state.value.manualEntryFavorites)
            assertEquals(listOf(recent), nextEditor.state.value.recentManualEntries)
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun categoryHistoryOnlyLearnsAcceptedExplicitEdits() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val cancelled = h.editor()
            val choice = cancelled.state.value.categories.first { !it.archived && it.type == TransactionType.EXPENSE }
            cancelled.chooseCategory(choice.name)
            assertTrue(h.preferences.categoryChoices.first().isEmpty())
            val editor = h.editor()
            editor.edit(title = "[TEST] category", amount = "10.00", accountId = 1)
            editor.chooseCategory(choice.name)
            assertNull(with(h) { editor.saveAndAwait() }.error)
            assertEquals(mapOf(choice.id to 1L), h.preferences.categoryChoices.first())
            val unchanged = h.editor(h.transactions.observeAll().first().single().id)
            unchanged.startEditing()
            unchanged.edit(title = "[TEST] renamed")
            assertNull(with(h) { unchanged.saveAndAwait() }.error)
            assertEquals(mapOf(choice.id to 1L), h.preferences.categoryChoices.first())
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun failedDebtLinkKeepsTheDraftAndLeavesNothingBehind() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val debtId = h.debt("[TEST] loan")
            val draftId = h.draft()
            val editor = h.editor(draftId = draftId, debts = failingLink(h.debts))
            // The editor only offers a debt whose list has loaded.
            withContext(Dispatchers.Default) { withTimeout(15_000) { editor.state.first { it.debts.isNotEmpty() } } }
            editor.edit(debtId = debtId)
            val failed = with(h) { editor.saveAndAwait() }

            assertEquals("Couldn't save the transaction. Try again.", failed.error)
            assertNotNull(h.db.ledgerDao().draft(draftId), "the draft must survive a failed save")
            assertTrue(h.db.transactionDao().all().isEmpty())
            assertTrue(h.db.transactionDao().pendingChanges().isEmpty())

            val retry = h.editor(draftId = draftId)
            withContext(Dispatchers.Default) { withTimeout(15_000) { retry.state.first { it.debts.isNotEmpty() } } }
            retry.edit(debtId = debtId)
            assertNull(with(h) { retry.saveAndAwait() }.error)
            assertNull(h.db.ledgerDao().draft(draftId))
            val saved = h.db.transactionDao().all().single()
            assertEquals("CONFIRMED", saved.status)
            assertEquals(saved.id, h.db.debtDao().observePayments().first().single().transactionId)
            assertEquals(listOf("UPSERT"), h.db.transactionDao().pendingChanges().map { it.operation })
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun failedRelinkRestoresTheOriginalLinkItsCreditAndTheRow() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val first = h.debt("[TEST] first")
            val second = h.debt("[TEST] second")
            val rowId = h.transactions.upsert(Transaction(title = "[TEST] payment", amountMinor = 10_000, type = TransactionType.EXPENSE,
                status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(), sourceApp = null,
                captureId = null, accountId = 1))
            h.debts.link(first, rowId, 4_000)
            val queueBefore = h.db.transactionDao().pendingChanges()

            val editor = h.editor(id = rowId, debts = failingLink(h.debts))
            editor.startEditing()
            withContext(Dispatchers.Default) { withTimeout(15_000) { editor.state.first { it.debts.size == 2 } } }
            editor.edit(amount = "150.00", debtId = second)
            val failed = with(h) { editor.saveAndAwait() }

            assertNotNull(failed.error)
            assertEquals(10_000L, h.transactions.byId(rowId)!!.amountMinor)
            val link = h.db.debtDao().observePayments().first().single()
            assertEquals(first, link.debtId)
            assertEquals(4_000L, link.creditedMinor)
            assertEquals(queueBefore, h.db.transactionDao().pendingChanges())
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun rejectedBillOccurrenceRollsBackTheNewTransaction() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val start = LocalDate(2026, 1, 15)
            val billId = h.bills.save(Bill(name = "[TEST] power", amountMinor = 20_000, accountId = 1, startsOn = start,
                repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = Clock.System.now()))
            // Not an occurrence of a monthly bill anchored on the 15th.
            val editor = h.editor(billId = billId, billDueOn = LocalDate(2026, 1, 20))
            val failed = with(h) { editor.saveAndAwait() }

            assertEquals("This bill changed. No payment was recorded; try again.", failed.error)
            assertTrue(h.db.transactionDao().all().isEmpty())
            assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
            assertTrue(h.db.billDao().paymentsFor(billId).isEmpty())

            val valid = h.editor(billId = billId, billDueOn = start)
            assertNull(with(h) { valid.saveAndAwait() }.error)
            val saved = h.db.transactionDao().all().single()
            assertEquals(saved.id, h.db.billDao().paymentsFor(billId).single().transactionId)
            assertEquals(1, h.db.billDao().byId(billId)!!.settled)
        } finally { h.close(); Dispatchers.resetMain() }
    }
}
