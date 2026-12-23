package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import okio.IOException
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class HomeAccountOrderTest {
    @Test fun bulkDeleteReviewKeepsConfirmedAndOtherAccountsAndUpdatesHome() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = object : DataStore<Preferences> {
            val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val transactions = DemoTransactions()
        val ledger = DemoLedger(transactions)
        transactions.observeAll().first().forEach { transactions.delete(it.id) }
        fun row(title: String, account: Long, status: TransactionStatus) = ph.notifly.domain.model.Transaction(
            title = "[TEST] $title", amountMinor = 100L, type = TransactionType.EXPENSE, status = status,
            category = "Other", occurredAt = kotlin.time.Clock.System.now(), sourceApp = null, captureId = null, accountId = account)
        val pending = transactions.upsert(row("pending", 1, TransactionStatus.NEEDS_REVIEW))
        val second = transactions.upsert(row("second", 1, TransactionStatus.NEEDS_REVIEW))
        val confirmed = transactions.upsert(row("confirmed", 1, TransactionStatus.CONFIRMED))
        val foreign = transactions.upsert(row("other account", 2, TransactionStatus.NEEDS_REVIEW))
        val changed = transactions.upsert(row("confirmed since selection", 1, TransactionStatus.NEEDS_REVIEW))
        val model = HomeModel(transactions, DemoAllowList(), AppPreferences(store), ledger,
            computeDispatcher = StandardTestDispatcher(testScheduler))
        val observer = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        try {
            runCurrent()
            transactions.upsert(transactions.byId(changed)!!.copy(status = TransactionStatus.CONFIRMED))
            runCurrent()
            val balance = model.state.value.net
            var done = false
            model.deleteAccountReview(1, setOf(pending, second, confirmed, foreign, changed, -1)) { done = true }
            runCurrent()
            assertTrue(done)
            assertEquals(setOf(confirmed, foreign, changed), transactions.observeAll().first().map { it.id }.toSet())
            assertEquals(1, model.state.value.rows.count { it.status == TransactionStatus.NEEDS_REVIEW })
            assertEquals(-100L, pendingNet(model.state.value.rows, model.state.value.accounts))
            assertEquals(balance, model.state.value.net)
            assertFalse(model.batchBusy.value)
        } finally { observer.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun movesPersistAndFailedMoveRestoresLastSavedOrder() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = object : DataStore<Preferences> {
            val state = MutableStateFlow(emptyPreferences())
            var fail = false
            var gate: CompletableDeferred<Unit>? = null
            override val data = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                gate?.await()
                if (fail) throw IOException("write failed")
                return transform(state.value).also { state.value = it }
            }
        }
        val transactions = DemoTransactions()
        val ledger = DemoLedger(transactions)
        // Keep this ordering fixture at two accounts; the demo also includes a card and bank.
        ledger.observeAccounts().first().filter { it.id > 2 }.forEach { ledger.deleteAccount(it.id) }
        val prefs = AppPreferences(store)
        val model = HomeModel(transactions, DemoAllowList(), prefs, ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
        val messages = mutableListOf<UiEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { messages.add(it) } }
        try {
            runCurrent()
            val net = model.state.value.net
            assertEquals(listOf(1L, 2L), model.state.value.accounts.map { it.account.id })
            model.reorderAccounts(listOf(2L, 1L))
            runCurrent()
            assertEquals(listOf(2L, 1L), prefs.homeAccountOrder.first())
            assertEquals(listOf(2L, 1L), model.state.value.accounts.map { it.account.id })
            assertEquals(false, model.savingOrder.first())

            store.fail = true
            store.gate = CompletableDeferred()
            model.reorderAccounts(listOf(1L, 2L))
            runCurrent()
            assertEquals(true, model.savingOrder.first())
            assertEquals(listOf(1L, 2L), model.state.value.accounts.map { it.account.id })
            model.reorderAccounts(listOf(2L, 1L)) // A pending write cannot be overtaken.
            store.gate!!.complete(Unit)
            runCurrent()
            assertEquals(listOf(2L, 1L), prefs.homeAccountOrder.first())
            assertEquals(listOf(2L, 1L), model.state.value.accounts.map { it.account.id })
            assertEquals(false, model.savingOrder.first())
            assertTrue(messages.last() is UiEvent.Message)
            assertEquals(net, model.state.value.net)

            ledger.saveAccount(ledger.observeAccounts().first().first { it.id == 2L }.copy(name = "A renamed wallet", archived = true))
            ledger.saveAccount(Account(3, "New account", AccountType.BANK))
            runCurrent()
            assertEquals(listOf(2L, 1L, 3L), model.state.value.accounts.map { it.account.id })

            val reopened = HomeModel(transactions, DemoAllowList(), AppPreferences(store), ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reopened.state.collect() }
            runCurrent()
            assertEquals(listOf(2L, 1L, 3L), reopened.state.value.accounts.map { it.account.id })
            reopened.viewModelScope.cancel()
        } finally {
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun adjustingBalanceRecordsOrSetsAndUndoes() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = object : DataStore<Preferences> {
            val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val transactions = DemoTransactions()
        val ledger = DemoLedger(transactions)
        val model = HomeModel(transactions, DemoAllowList(), AppPreferences(store), ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
        val messages = mutableListOf<UiEvent.Message>()
        val events = mutableListOf<UiEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { events.add(it); if (it is UiEvent.Message) messages.add(it) } }
        fun savings() = model.state.value.accounts.single { it.account.id == 4L }
        try {
            runCurrent()
            val before = transactions.observeAll().first().toSet()
            val net = model.state.value.net
            val lockedBefore = model.state.value.locked
            assertEquals(2_500_000L, savings().estimate)

            // Recorded: a confirmed adjustment for the difference, so it counts toward income.
            model.adjustBalance(4, 2_600_000, record = true)
            runCurrent()
            val adjustment = transactions.observeAll().first().single { it !in before }
            assertEquals(listOf(TransactionType.INCOME, TransactionStatus.CONFIRMED, BALANCE_ADJUSTMENT, 100_000L, 4L),
                listOf(adjustment.type, adjustment.status, adjustment.category, adjustment.amountMinor, adjustment.accountId))
            assertEquals(2_600_000L, savings().estimate)
            assertEquals(net, model.state.value.net) // the demo savings account is locked, so the headline balance ignores it
            assertEquals(100_000L, model.state.value.locked - lockedBefore)
            messages.last().onUndo!!.invoke()
            runCurrent()
            assertEquals(before, transactions.observeAll().first().toSet())
            assertEquals(2_500_000L, savings().estimate)

            model.adjustBalance(4, 2_500_000, record = true)
            runCurrent()
            assertEquals(before, transactions.observeAll().first().toSet())
            assertNull(messages.last().onUndo)

            // Set only: no transaction, the balance restarts from the entered value.
            model.adjustBalance(4, 2_000_000, record = false)
            runCurrent()
            assertEquals(before, transactions.observeAll().first().toSet())
            assertEquals(2_000_000L, savings().estimate)
            assertNotNull(savings().manual)
            messages.last().onUndo!!.invoke()
            runCurrent()
            assertEquals(2_500_000L, savings().estimate)
            assertNull(savings().manual)

            // Reset shows no message, yet an earlier Undo must not put the old balance back over it.
            model.setBalance(4, null)
            runCurrent()
            assertEquals(UiEvent.Changed, events.last())
        } finally {
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
