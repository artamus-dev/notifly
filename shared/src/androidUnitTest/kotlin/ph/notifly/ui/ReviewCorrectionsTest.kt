package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.savedstate.SavedState
import androidx.savedstate.write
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

    @Test fun capturedDraftCorrectionMovesToReviewWithoutConfirmationAndAccountFilterUpdates() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger, initialFilters = TransactionFilters(needsReview = true), computeDispatcher = UnconfinedTestDispatcher(testScheduler))
        try {
            h.seed()
            val draftId = h.draft()
            val draft = withContext(Dispatchers.Default) { withTimeout(15_000) { model.state.first { it.rows.any { row -> row.id == -draftId } } } }.rows.single()
            val category = h.ledger.observeCategories().first().first { it.name == "Other" && it.type == draft.type }
            model.startCorrection(draft)
            model.editCorrection(model.correction!!.copy(amount = "100.01", accountId = 1, categoryId = category.id))
            model.saveCorrection().join()
            val saved = h.transactions.observeAll().first().single()
            assertEquals(10_001, saved.amountMinor)
            assertEquals(TransactionStatus.NEEDS_REVIEW, saved.status)
            assertTrue(h.ledger.observeDrafts().first().isEmpty())
            assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
            assertNull(model.correction)
            model.reviewFilter(ReviewFilter.ACCOUNTS)
            withContext(Dispatchers.Default) { withTimeout(15_000) { model.state.first { it.reviewFilter == ReviewFilter.ACCOUNTS && it.rows.isEmpty() } } }
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun failedSaveKeepsDraftAndTypedFieldsAcrossRecreation() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = harness()
        val saved = SavedStateHandle()
        val failing = object : TransactionRepository by h.transactions {
            override suspend fun upsert(transaction: Transaction): Long { h.transactions.upsert(transaction); error("[TEST] write failed") }
        }
        val model = TransactionsModel(failing, h.ledger, savedState = saved)
        var restored: TransactionsModel? = null
        try {
            h.seed()
            h.draft()
            val draft = h.ledger.observeDrafts().first().single().reviewRow()
            val category = h.ledger.observeCategories().first().first { it.type == draft.type && it.name == "Other" }
            model.editCorrection(InlineCorrection(draft.id, "25.67", 1, category.id, amountText(draft.amountMinor), 1, null))
            model.saveCorrection().join()
            assertTrue(h.transactions.observeAll().first().isEmpty())
            assertEquals(1, h.ledger.observeDrafts().first().size)
            assertEquals("25.67", model.correction?.amount)
            assertNotNull(model.correction?.error)
            val recreated = TransactionsModel(h.transactions, h.ledger, savedState = saved)
            restored = recreated
            assertEquals(model.correction, recreated.correction)
            assertTrue(recreated.correction!!.dirty)
            withContext(Dispatchers.Default) { withTimeout(15_000) { recreated.state.first { it.filters.needsReview && it.rows.any { row -> row.id == draft.id } } } }
        } finally { restored?.viewModelScope?.cancel(); model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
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

    @Test fun prefilledCategoryIsNotAnEditAndStillGuardsAgainstOutsideChanges() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = harness()
        val saved = SavedStateHandle()
        val model = TransactionsModel(h.transactions, h.ledger, savedState = saved)
        var restored: TransactionsModel? = null
        try {
            h.seed()
            h.draft()
            val draft = h.ledger.observeDrafts().first().single()
            val row = draft.reviewRow()
            assertNull(row.categoryId)
            val categories = withContext(Dispatchers.Default) { withTimeout(15_000) { model.bulkCategories.first { it.isNotEmpty() } } }
            val other = categories.first { it.type == row.type && it.name == row.category }

            model.startCorrection(row)
            assertEquals(other.id, model.correction!!.categoryId)
            assertFalse(model.correction!!.dirty)
            val recreated = TransactionsModel(h.transactions, h.ledger, savedState = saved)
            restored = recreated
            assertEquals(model.correction, recreated.correction)
            assertTrue(model.correction!!.copy(amount = "1.00").dirty)
            assertTrue(model.correction!!.copy(categoryId = null).dirty)
            // State written before openedCategory existed still loads.
            saved.get<SavedState>("review-correction")!!.write { remove("openedCategory") }
            assertEquals(model.correction!!.copy(openedCategory = null), saved.loadReviewCorrection())

            h.ledger.deleteDraft(draft.id)
            h.ledger.restoreDraft(draft.copy(amountMinor = draft.amountMinor + 1))
            model.saveCorrection().join()
            assertNotNull(model.correction?.error)
            assertTrue(h.transactions.observeAll().first().isEmpty())

            model.startCorrection(h.ledger.observeDrafts().first().single().reviewRow())
            model.saveCorrection().join()
            assertNull(model.correction)
            assertEquals(other.id, h.transactions.observeAll().first().single().categoryId)
        } finally { restored?.viewModelScope?.cancel(); model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun staleDuplicateAndZeroAmountCannotBeSavedOrConfirmed() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger)
        try {
            h.seed()
            val id = h.transactions.upsert(row())
            val original = h.transactions.byId(id)!!
            model.editCorrection(InlineCorrection(id, "0.00", 1, original.categoryId, amountText(original.amountMinor), 1, original.categoryId))
            model.saveCorrection().join()
            assertEquals(original, h.transactions.byId(id))
            assertEquals("0.00", model.correction?.amount)
            val ref = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] duplicate"))
            h.transactions.upsert(original.copy(identifiers = ref))
            h.transactions.upsert(row().copy(identifiers = ref))
            model.editCorrection(model.correction!!.copy(amount = "20.00"))
            model.saveCorrection().join()
            assertEquals(original.amountMinor, h.transactions.byId(id)!!.amountMinor)
            var done = false
            model.confirmAll(listOf(original)) { done = true }.join()
            assertFalse(done)
            assertTrue(h.transactions.observeAll().first().none { it.status == TransactionStatus.CONFIRMED })
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }
}
