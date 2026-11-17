package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*

/** Model-only fake; database atomicity is exercised by TransactionRecoveryTest. */
private class RecoverableDemo(private val delegate: DemoTransactions = DemoTransactions()) : TransactionRepository by delegate {
    var fail = false
    override suspend fun deleteRecoverably(expected: List<Transaction>): suspend () -> Unit {
        check(!fail) { "delete failed" }
        val rows = expected.distinctBy { it.id }
        require(rows.all { delegate.byId(it.id) == it })
        rows.forEach { delegate.delete(it.id) }
        var used = false
        return {
            check(!used)
            check(rows.all { delegate.byId(it.id) == null })
            rows.forEach { delegate.upsert(it) }
            used = true
        }
    }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class BatchRecoveryModelTest {
    @Test fun transactionsBulkEmitsExecutableUndoAndCompletesOnlyOnSuccess() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = RecoverableDemo()
        val model = TransactionsModel(repo, DemoLedger(repo), computeDispatcher = StandardTestDispatcher(testScheduler))
        val events = mutableListOf<UiEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { events.add(it) } }
        try {
            val rows = repo.observeAll().first()
            var done = false
            model.deleteAll(rows) { done = true }; runCurrent()
            assertTrue(done)
            assertTrue(repo.observeAll().first().isEmpty())
            assertNotNull(assertIs<UiEvent.Message>(events.single()).onUndo).invoke()
            assertEquals(rows.toSet(), repo.observeAll().first().toSet())
            events.clear(); done = false; repo.fail = true
            model.deleteAll(rows) { done = true }; runCurrent()
            assertFalse(done)
            assertFalse(model.batchBusy.value)
            assertEquals(rows.toSet(), repo.observeAll().first().toSet())
            assertNull(assertIs<UiEvent.Message>(events.single()).onUndo)
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun accountReviewEmitsUndoForEligibleRowsAndDoesNotCompleteOnFailure() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repo = RecoverableDemo()
        val prefs = AppPreferences(object : DataStore<Preferences> {
            private val values = MutableStateFlow(emptyPreferences())
            override val data = values
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences = transform(values.value).also { values.value = it }
        })
        val model = HomeModel(repo, DemoAllowList(), prefs, DemoLedger(repo), computeDispatcher = StandardTestDispatcher(testScheduler))
        val events = mutableListOf<UiEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { events.add(it) } }
        try {
            val pending = repo.byId(2)!!
            var done = false
            model.deleteAccountReview(1, setOf(1, 2)) { done = true }; runCurrent()
            assertTrue(done)
            assertNotNull(repo.byId(1)); assertNull(repo.byId(2))
            assertNotNull(assertIs<UiEvent.Message>(events.single()).onUndo).invoke()
            assertEquals(pending, repo.byId(2))
            events.clear(); done = false; repo.fail = true
            model.deleteAccountReview(1, setOf(2)) { done = true }; runCurrent()
            assertFalse(done); assertFalse(model.batchBusy.value)
            assertEquals(pending, repo.byId(2))
            assertNull(assertIs<UiEvent.Message>(events.single()).onUndo)
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }
}
