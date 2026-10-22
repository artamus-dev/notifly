package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import kotlin.random.Random
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class DebtLinkTest {
    @Test fun recordingAPaymentLinksItAndOnlyConfirmedLinksReduceWhatIsLeft() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = object : DataStore<Preferences> {
            override val data = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
        }
        val rows = demoRows(Random(7))
        val transactions = DemoTransactions(rows)
        val debts = DemoDebts(rows)
        val ledger = DemoLedger(transactions)
        suspend fun remaining() = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), transactions.observeAll().first(), localToday().first())
            .single { it.debt.id == 1L }.remainingMinor
        val before = remaining()
        val editor = EditorModel(transactions, 0L, ledger = ledger, apps = DemoAllowList(), debts = debts, payingDebtId = 1)
        val list = DebtsModel(debts, transactions, ledger, AppPreferences(store), computeDispatcher = StandardTestDispatcher(testScheduler))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { editor.events.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { list.events.collect() }
        try {
            runCurrent()
            val prefilled = editor.state.value
            assertEquals(TransactionType.EXPENSE, prefilled.type)
            assertEquals(DEBT_PAYMENTS_CATEGORY, prefilled.category)
            assertEquals(1L, prefilled.debtId)
            assertEquals("1850.00", prefilled.amount)
            // Income can't pay a debt you owe, so switching type drops the link and switching back doesn't restore it silently.
            editor.edit(type = TransactionType.INCOME)
            assertNull(editor.state.value.debtId)
            editor.edit(type = TransactionType.EXPENSE, debtId = 1, title = "[TEST] debt payment", accountId = 1)
            editor.save()
            runCurrent()
            val saved = transactions.observeAll().first().single { it.title == "[TEST] debt payment" }
            assertEquals(1L, debts.observePayments().first().single { it.transactionId == saved.id }.debtId)
            assertEquals(before - 185_000, remaining())

            // A payment still in review links as pending and leaves the remaining amount alone.
            val reviewId = transactions.upsert(saved.copy(id = 0, title = "[TEST] pending debt payment", status = TransactionStatus.NEEDS_REVIEW))
            list.link(debts.byId(1)!!, transactions.byId(reviewId)!!)
            runCurrent()
            assertEquals(TransactionStatus.NEEDS_REVIEW, transactions.byId(reviewId)!!.status)
            assertEquals(before - 185_000, remaining())
            val status = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), transactions.observeAll().first(), localToday().first()).single { it.debt.id == 1L }
            assertTrue(status.pendingMinor >= 185_000)
            transactions.delete(reviewId)
            transactions.delete(saved.id)
        } finally {
            editor.viewModelScope.cancel()
            list.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun aPlanBilledToACardSavesTheCardAndLeavesOutPaidBefore() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val rows = demoRows(Random(7))
        val transactions = DemoTransactions(rows)
        val debts = DemoDebts(rows)
        val editor = DebtEditorModel(debts, transactions, 0, ledger = DemoLedger(transactions))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { editor.events.collect() }
        try {
            runCurrent()
            val card = editor.state.value.cards.single()
            assertEquals(AccountType.CARD, card.type)
            editor.edit(name = "[TEST] Phone", principal = "36000", installment = "3000", count = "12", paidBefore = "3000", cardAccountId = card.id)
            assertTrue(editor.state.value.billedToCard)
            // Money owed to you can't be billed to your card.
            editor.edit(direction = DebtDirection.OWED_TO_ME)
            assertFalse(editor.state.value.billedToCard)
            editor.edit(direction = DebtDirection.I_OWE)
            editor.save()
            runCurrent()
            val saved = debts.observeDebts().first().single { it.name == "[TEST] Phone" }
            assertEquals(card.id, saved.cardAccountId)
            assertEquals(0L, saved.paidBeforeMinor)
            assertFailsWith<IllegalArgumentException> { debts.link(saved.id, rows.first { it.type == TransactionType.EXPENSE }.id) }
        } finally {
            editor.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun anOpenDebtPrefillsWhatIsLeftAndAPartialCreditSurvivesUndo() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = object : DataStore<Preferences> {
            override val data = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
        }
        val rows = demoRows(Random(7))
        val transactions = DemoTransactions(rows)
        val debts = DemoDebts(rows)
        val ledger = DemoLedger(transactions)
        // Debt 3 is an open ₱5,000 IOU with ₱500 already paid and no installment to suggest.
        suspend fun remaining() = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), transactions.observeAll().first(), localToday().first())
            .single { it.debt.id == 3L }.remainingMinor
        val editor = EditorModel(transactions, 0L, ledger = ledger, apps = DemoAllowList(), debts = debts, payingDebtId = 3)
        val list = DebtsModel(debts, transactions, ledger, AppPreferences(store), computeDispatcher = StandardTestDispatcher(testScheduler))
        val events = mutableListOf<UiEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { editor.events.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { list.events.collect { events += it } }
        try {
            runCurrent()
            assertEquals("4500.00", editor.state.value.amount)

            // ₱3,000 of a ₱6,000 dinner counts toward the IOU.
            val template = rows.first { it.type == TransactionType.EXPENSE }
            val dinnerId = transactions.upsert(template.copy(id = 0, title = "[TEST] dinner", amountMinor = 600_000, status = TransactionStatus.CONFIRMED))
            val dinner = transactions.byId(dinnerId)!!
            list.link(debts.byId(3)!!, dinner, 300_000)
            runCurrent()
            assertEquals(150_000, remaining())

            list.unlink(debts.byId(3)!!, dinner)
            runCurrent()
            assertEquals(450_000, remaining())
            (events.last() as UiEvent.Message).onUndo!!()
            assertEquals(300_000L, debts.observePayments().first().single { it.transactionId == dinnerId }.creditedMinor)

            // Deleting the transaction drops the link; Undo restores it with the same credit.
            val restore = debtLinkRestorer(debts, dinnerId)!!
            debts.unlink(dinnerId)
            restore()
            assertEquals(150_000, remaining())

            // Changing the amount counted moves what is left; Undo puts the old credit back.
            list.setCredit(debts.byId(3)!!, dinner, 200_000)
            runCurrent()
            assertEquals(250_000, remaining())
            (events.last() as UiEvent.Message).onUndo!!()
            assertEquals(150_000, remaining())
            list.setCredit(debts.byId(3)!!, dinner, 600_000)
            runCurrent()
            assertNull(debts.observePayments().first().single { it.transactionId == dinnerId }.creditedMinor)

            debts.unlink(dinnerId)
            transactions.delete(dinnerId)
        } finally {
            editor.viewModelScope.cancel()
            list.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}
