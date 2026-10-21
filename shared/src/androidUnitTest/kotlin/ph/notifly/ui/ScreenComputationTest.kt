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
import ph.notifly.domain.repository.TransactionRepository
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenComputationTest {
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
