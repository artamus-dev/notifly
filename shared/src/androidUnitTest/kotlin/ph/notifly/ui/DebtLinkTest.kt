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
        suspend fun remaining() = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), transactions.observeAll().first())
            .single { it.debt.id == 1L }.remainingMinor
        val before = remaining()
        val editor = EditorModel(transactions, 0L, ledger = ledger, apps = DemoAllowList(), debts = debts, payingDebtId = 1)
        val list = DebtsModel(debts, transactions, ledger, AppPreferences(store))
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
            val status = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), transactions.observeAll().first()).single { it.debt.id == 1L }
            assertTrue(status.pendingMinor >= 185_000)
            transactions.delete(reviewId)
            transactions.delete(saved.id)
        } finally {
            editor.viewModelScope.cancel()
            list.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}
