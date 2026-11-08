package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.DebtEntity
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TransactionReuseTest {
    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())
    private fun row(status: TransactionStatus = TransactionStatus.CONFIRMED) = Transaction(
        title = "[TEST] lunch", amountMinor = 12_345, type = TransactionType.EXPENSE, status = status,
        category = "Other", occurredAt = Clock.System.now(), sourceApp = "test.app", captureId = null, accountId = 1)

    @Test fun duplicateIsUnsavedManualEntryKeepsOpenDebtAndRestoresWithoutOverwritingOriginal() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val h = harness()
        try {
            h.seed()
            val id = h.transactions.upsert(row())
            val original = h.transactions.byId(id)!!
            val debtId = h.debt("[TEST] debt")
            h.debts.link(debtId, id)
            val saved = SavedStateHandle()
            suspend fun duplicate() = EditorModel(h.transactions, 0, ledger = h.ledger, apps = h.apps, debts = h.debts,
                duplicateId = id, savedState = saved).also { h.editors += it; with(h) { it.awaitReady() } }
            val editor = duplicate()
            val state = editor.state.value
            assertNull(state.original)
            assertFalse(state.viewing)
            assertEquals("123.45", state.amount)
            assertEquals(original.title, state.title)
            assertNull(state.sourceApp)
            assertNull(state.captureId)
            assertNull(state.identifiers)
            assertEquals(debtId, state.debtId)
            assertNull(state.todoId)
            assertEquals(1, h.transactions.observeAll().first().size)
            editor.edit(title = "[TEST] copied lunch")
            // Persist the edit before simulating destruction; yield() cannot drain a separate Main scheduler.
            runCurrent()
            assertEquals("[TEST] copied lunch", saved.loadEditorDraft("editor-draft")?.title)
            editor.viewModelScope.cancel()
            val restored = duplicate()
            assertEquals("[TEST] copied lunch", restored.state.value.title)
            with(h) { restored.saveAndAwait() }
            val rows = h.transactions.observeAll().first()
            assertEquals(2, rows.size)
            assertEquals(original, h.transactions.byId(id))
            val copy = rows.single { it.id != id }
            assertEquals(original.amountMinor, copy.amountMinor)
            assertNull(copy.sourceApp)
            assertEquals(TransactionStatus.CONFIRMED, copy.status)
            assertEquals(setOf(id, copy.id), h.debts.observePayments().first().map { it.transactionId }.toSet())
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun duplicateOfPaymentThatRepaidTheDebtLeavesDebtUnselected() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val id = h.transactions.upsert(row())
            // paidOffAt stays null: the confirmed payment alone covers what remains.
            val debtId = h.db.debtDao().save(DebtEntity(name = "[TEST] repaid", counterparty = "", direction = DebtDirection.I_OWE.name,
                kind = DebtKind.OPEN.name, principalMinor = 100_000, totalPayableMinor = 100_000, paidBeforeMinor = 100_000 - 12_345,
                installmentMinor = null, installmentCount = null, repeats = null, firstDueDay = null, disbursementTransactionId = null,
                note = "", paidOffAtMillis = null, remindedForDay = null, createdAtMillis = 0))
            h.debts.link(debtId, id)
            val editor = EditorModel(h.transactions, 0, ledger = h.ledger, apps = h.apps, debts = h.debts, duplicateId = id)
            h.editors += editor
            with(h) { editor.awaitReady() }
            assertNull(editor.state.value.debtId)
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun duplicateTransferKeepsExplicitFeeOnAnAccountNowMarkedFree() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            h.db.ledgerDao().saveAccount(Account(2, "[TEST] destination", AccountType.BANK))
            val id = h.transactions.upsert(row().copy(type = TransactionType.TRANSFER, toAccountId = 2,
                category = "Transfer", feeMinor = 1_234))
            h.db.ledgerDao().saveAccount(Account(1, "[TEST] origin", AccountType.WALLET, freeTransfer = true))
            val editor = EditorModel(h.transactions, 0, ledger = h.ledger, apps = h.apps, duplicateId = id)
            h.editors += editor
            with(h) { editor.awaitReady() }
            assertEquals("12.34", editor.state.value.fee)
            assertTrue(editor.state.value.feeRequired)
            editor.edit(fee = "")
            assertTrue(editor.state.value.feeRequired, "Clearing a copied fee must keep the field editable")
            editor.edit(fee = "12.34")
            with(h) { editor.saveAndAwait() }
            val copy = h.transactions.observeAll().first().single { it.id != id }
            assertEquals(1_234L, copy.feeMinor)
            assertEquals(2L, copy.toAccountId)
            assertEquals(12_345L, copy.amountMinor)
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun bulkCategoryKeepsLatestFieldsAndStatusAndSkipsOtherTypes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger)
        try {
            h.seed()
            val category = h.ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name != "Other" }
            val ids = listOf(h.transactions.upsert(row()), h.transactions.upsert(row(TransactionStatus.NEEDS_REVIEW)),
                h.transactions.upsert(row().copy(type = TransactionType.INCOME)))
            val selected = ids.map { h.transactions.byId(it)!! }
            h.transactions.upsert(selected[0].copy(title = "[TEST] newer edit", amountMinor = 98_765))
            model.changeCategory(selected + selected[0], category.id).join()
            assertEquals(category.id, h.transactions.byId(ids[0])!!.categoryId)
            assertEquals("[TEST] newer edit", h.transactions.byId(ids[0])!!.title)
            assertEquals(98_765L, h.transactions.byId(ids[0])!!.amountMinor)
            assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(ids[1])!!.status)
            assertEquals(category.name, h.transactions.byId(ids[1])!!.category)
            assertEquals(selected[2], h.transactions.byId(ids[2]))
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun bulkCategorySkipsRowsAlreadyInTheCategory() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        var writes = 0
        val counting = object : TransactionRepository by h.transactions {
            override suspend fun upsert(transaction: Transaction): Long { writes++; return h.transactions.upsert(transaction) }
        }
        val model = TransactionsModel(counting, h.ledger)
        try {
            h.seed()
            val category = h.ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name != "Other" }
            val already = h.transactions.byId(h.transactions.upsert(row().copy(category = category.name, categoryId = category.id)))!!
            val other = h.transactions.byId(h.transactions.upsert(row()))!!
            model.changeCategory(listOf(already, other), category.id).join()
            assertEquals(1, writes)
            assertEquals(already, h.transactions.byId(already.id))
            assertEquals(category.id, h.transactions.byId(other.id)!!.categoryId)
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun bulkCategoryFailureRollsBackAndKeepsSelection() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        var writes = 0
        val failing = object : TransactionRepository by h.transactions {
            override suspend fun upsert(transaction: Transaction): Long {
                check(++writes < 3) { "[TEST] storage failed" }
                return h.transactions.upsert(transaction)
            }
        }
        val model = TransactionsModel(failing, h.ledger)
        try {
            h.seed()
            val category = h.ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name != "Other" }
            val rows = (1..3).map { h.transactions.byId(h.transactions.upsert(row(TransactionStatus.NEEDS_REVIEW)))!! }
            var done = false
            model.changeCategory(rows, category.id) { done = true }.join()
            assertFalse(done)
            assertFalse(model.batchBusy.value)
            assertEquals(rows.toSet(), h.transactions.observeAll().first().toSet())
            assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }
}

