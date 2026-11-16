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
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.*
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenComputationTest {
    private fun performanceRows(): List<Transaction> = listOf(
        Transaction(id = 1, title = "[TEST] Salary", amountMinor = 10_000, type = TransactionType.INCOME,
            status = TransactionStatus.CONFIRMED, category = "Income", occurredAt = Instant.fromEpochMilliseconds(2_000),
            sourceApp = null, captureId = null, accountId = 1),
        Transaction(id = 2, title = "[TEST] Groceries", amountMinor = 500, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Food", occurredAt = Instant.fromEpochMilliseconds(1_000),
            sourceApp = null, captureId = null, accountId = 1),
    )

    private class ObservedTransactions(private val demo: DemoTransactions) : TransactionRepository by demo {
        var observeCalls = 0
        var subscriptions = 0
        var active = 0
        var reads = 0
        override fun observeAll(): Flow<List<Transaction>> {
            observeCalls++
            return flow {
                subscriptions++
                active++
                try { emitAll(demo.observeAll().onEach { reads++ }) }
                finally { active-- }
            }
        }
    }

    @Test fun transactionCollectorsShareOneSubscriptionStopAfterGracePeriodAndRestartWithLatestRows() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val initial = performanceRows()
        val demo = DemoTransactions(initial)
        val repository = ObservedTransactions(demo)
        val model = TransactionsModel(repository, DemoLedger(demo), computeDispatcher = StandardTestDispatcher(testScheduler))
        val firstStates = mutableListOf<TransactionsState>()
        val secondStates = mutableListOf<TransactionsState>()
        val first = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect { firstStates += it } }
        val second = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect { secondStates += it } }
        try {
            runCurrent()
            assertEquals(initial, firstStates.last().rows)
            assertEquals(initial, secondStates.last().rows)
            assertEquals(1, repository.subscriptions)
            assertEquals(1, repository.active)

            first.cancel()
            advanceTimeBy(5_000)
            runCurrent()
            assertEquals(1, repository.active)
            val updated = initial.first().copy(title = "[TEST] Updated salary")
            demo.upsert(updated)
            runCurrent()
            assertEquals(listOf(updated, initial.last()), secondStates.last().rows)

            second.cancel()
            runCurrent()
            advanceTimeBy(4_999)
            runCurrent()
            assertEquals(1, repository.active)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(0, repository.active)
            val readsBeforeRestart = repository.reads
            val latest = updated.copy(title = "[TEST] Changed while stopped")
            demo.upsert(latest)
            runCurrent()
            assertEquals(readsBeforeRestart, repository.reads)

            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect { firstStates += it } }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect { secondStates += it } }
            runCurrent()
            assertEquals(2, repository.subscriptions)
            assertEquals(1, repository.active)
            assertEquals(1, repository.observeCalls)
            assertEquals(listOf(latest, initial.last()), firstStates.last().rows)
            assertEquals(listOf(latest, initial.last()), secondStates.last().rows)
        } finally {
            backgroundScope.cancel()
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun transactionSearchAndFiltersChangeRowsWithoutResubscribingOrReadingSourceAgain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val rows = performanceRows()
        val demo = DemoTransactions(rows)
        val repository = ObservedTransactions(demo)
        val ledger = object : LedgerRepository by DemoLedger(demo) {
            override fun observeDrafts() = flowOf(emptyList<CapturedDraft>())
        }
        val model = TransactionsModel(repository, ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
        val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        try {
            runCurrent()
            assertEquals(rows, model.state.value.rows)
            assertEquals(1, repository.reads)
            model.search("groceries")
            runCurrent()
            assertEquals(listOf(rows.last()), model.state.value.rows)
            model.filter(TransactionFilters(types = setOf(TransactionType.INCOME)))
            runCurrent()
            assertEquals(emptyList(), model.state.value.rows)
            model.search("")
            runCurrent()
            assertEquals(listOf(rows.first()), model.state.value.rows)
            model.filter(TransactionFilters(needsReview = true))
            runCurrent()
            assertEquals(listOf(rows.last()), model.state.value.rows)
            model.filter(TransactionFilters())
            runCurrent()
            assertEquals(rows, model.state.value.rows)
            assertEquals(1, repository.observeCalls)
            assertEquals(1, repository.subscriptions)
            assertEquals(1, repository.active)
            assertEquals(1, repository.reads)
        } finally {
            collect.cancel()
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        override val data = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
    })

    @Test fun missingOptionalDiagnosticsDoesNotPreventReadFailureRecovery() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        org.koin.core.context.startKoin { }
        val demo = DemoTransactions()
        val repository = object : TransactionRepository by demo {
            override fun observeAll() = flow<List<ph.notifly.domain.model.Transaction>> { error("[TEST] read failure") }
        }
        val model = TransactionsModel(repository, DemoLedger(demo), computeDispatcher = StandardTestDispatcher(testScheduler))
        val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        try {
            runCurrent()
            assertEquals(ReadState(failed = true), model.readState.value)
        } finally {
            collect.cancel()
            model.viewModelScope.cancel()
            runCurrent()
            org.koin.core.context.stopKoin()
            Dispatchers.resetMain()
        }
    }

    @Test fun historyAggregationRunsOnTheComputeDispatcherAndStillLoads() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler, "UI"))
        val compute = StandardTestDispatcher(testScheduler, "aggregation")
        try {
            for (screen in listOf("bills", "debts", "year", "category")) {
                val demo = DemoTransactions()
                var dispatcher: ContinuationInterceptor? = null
                val transactions = object : TransactionRepository by demo {
                    override fun observeAll() = flow {
                        dispatcher = currentCoroutineContext()[ContinuationInterceptor]
                        emitAll(demo.observeAll())
                    }
                }
                val ledger = DemoLedger(demo)
                val model: ScreenModel = when (screen) {
                    "bills" -> BillsModel(DemoBills(), transactions, ledger, preferences(), computeDispatcher = compute)
                    "debts" -> DebtsModel(DemoDebts(), transactions, ledger, preferences(), computeDispatcher = compute)
                    "year" -> YearModel(transactions, preferences(), null, 2026, ledger, computeDispatcher = compute)
                    else -> CategoryBreakdownModel(transactions, preferences(), ledger, null, 1, null, null, computeDispatcher = compute)
                }
                val state: Flow<*> = when (model) {
                    is BillsModel -> model.state
                    is DebtsModel -> model.state
                    is YearModel -> model.state
                    is CategoryBreakdownModel -> model.state
                    else -> error("Unexpected model")
                }
                val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.collect() }
                try {
                    runCurrent()
                    assertSame(compute, dispatcher, screen)
                    assertEquals(ReadState(loaded = true), model.readState.value, screen)
                } finally {
                    collect.cancel()
                    model.viewModelScope.cancel()
                    runCurrent()
                }
            }
        } finally { Dispatchers.resetMain() }
    }
}
