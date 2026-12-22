package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.LocalDate
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.CardStatement
import ph.notifly.domain.model.StatementDraft
import ph.notifly.domain.repository.CardStatementRepository
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class HomeStatementSaveTest {
    private val statement = CardStatement(cardAccountId = 3, closingOn = LocalDate(2030, 1, 5), closingBalanceMinor = 500_000,
        minimumDueMinor = 50_000, dueOn = LocalDate(2030, 1, 25))

    private class FakeStatements(val failure: Exception?) : CardStatementRepository {
        var saves = 0
        override fun observeStatements() = flowOf(emptyList<CardStatement>())
        override suspend fun save(statement: CardStatement, today: LocalDate): Long { failure?.let { throw it }; saves++; return 1 }
        override suspend fun delete(id: Long) {}
        override fun observeDrafts() = flowOf(emptyList<StatementDraft>())
        override suspend fun confirmDraft(draftId: Long, statement: CardStatement, today: LocalDate) = save(statement, today)
        override suspend fun restoreDraft(draft: StatementDraft) {}
        override suspend fun deleteDraft(id: Long) {}
    }

    private fun TestScope.saveWith(repo: CardStatementRepository?): List<Boolean> {
        val store = object : DataStore<Preferences> {
            override val data = MutableStateFlow(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(data.value)
        }
        val transactions = DemoTransactions()
        val model = HomeModel(transactions, DemoAllowList(), AppPreferences(store), DemoLedger(transactions),
            computeDispatcher = StandardTestDispatcher(testScheduler), statements = repo)
        val results = mutableListOf<Boolean>()
        try {
            model.saveStatement(statement) { results += it }
            runCurrent()
        } finally { model.viewModelScope.cancel(); runCurrent() }
        return results
    }

    @Test fun reportsSavedOnlyAfterTheStatementIsStored() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val ok = FakeStatements(null)
            assertEquals(listOf(true), saveWith(ok))
            assertEquals(1, ok.saves)
            // A duplicate closing date or a storage error keeps the form open with its figures.
            assertEquals(listOf(false), saveWith(FakeStatements(IllegalArgumentException("This card already has a statement for that closing date."))))
            assertEquals(listOf(false), saveWith(FakeStatements(IllegalStateException("[TEST] disk full"))))
            assertEquals(listOf(false), saveWith(null))
        } finally { Dispatchers.resetMain() }
    }
}
