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
import ph.notifly.domain.model.Account
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class RemainingReadErrorsTest {
    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        override val data = flowOf(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
    })

    @Test fun remainingScreensRecoverFromAnInitialReadFailure() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for (screen in listOf("bills", "debts", "year", "category")) {
                val demo = DemoTransactions()
                var failed = true
                val transactions = object : TransactionRepository by demo {
                    override fun observeAll() = flow {
                        if (failed) throw IllegalStateException("[TEST] read failed")
                        emitAll(demo.observeAll())
                    }
                }
                val ledger = DemoLedger(demo)
                val model: ScreenModel = when (screen) {
                    "bills" -> BillsModel(DemoBills(), transactions, ledger, preferences(), computeDispatcher = StandardTestDispatcher(testScheduler))
                    "debts" -> DebtsModel(DemoDebts(), transactions, ledger, preferences(), computeDispatcher = StandardTestDispatcher(testScheduler))
                    "year" -> YearModel(transactions, preferences(), null, 2026, ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
                    else -> CategoryBreakdownModel(transactions, preferences(), ledger, null, 1, null, null, computeDispatcher = StandardTestDispatcher(testScheduler))
                }
                val state: Flow<*> = when (model) {
                    is BillsModel -> model.state
                    is DebtsModel -> model.state
                    is YearModel -> model.state
                    is CategoryBreakdownModel -> model.state
                    else -> error("unexpected model")
                }
                val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { state.collect() }
                try {
                    runCurrent()
                    assertEquals(ReadState(failed = true), model.readState.value, screen)
                    failed = false
                    model.retryRead()
                    runCurrent()
                    assertEquals(ReadState(loaded = true), model.readState.value, screen)
                } finally { collector.cancel(); model.viewModelScope.cancel(); runCurrent() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun aHistoryUpdateKeepsAFailedLookupVisible() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoTransactions()
        val base = DemoLedger(demo)
        val ledger = object : LedgerRepository by base {
            override fun observeAccounts() = flow<List<Account>> { throw IllegalStateException("[TEST] account lookup failed") }
        }
        val model = EditorModel(demo, 0, ledger = ledger, apps = DemoAllowList(), computeDispatcher = StandardTestDispatcher(testScheduler))
        try {
            runCurrent()
            assertTrue(model.readState.value.failed)
            demo.upsert(demo.observeAll().first().first().copy(id = 0, title = "[TEST] later"))
            runCurrent()
            assertTrue(model.readState.value.failed)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun editorLookupRetryPreservesTypedFields() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for (editor in listOf("transaction", "bill", "debt")) {
                val demo = DemoTransactions()
                val base = DemoLedger(demo)
                var failed = true
                val ledger = object : LedgerRepository by base {
                    override fun observeAccounts() = flow {
                        if (failed) throw IllegalStateException("[TEST] account lookup failed")
                        emitAll(base.observeAccounts())
                    }
                }
                val transactions = object : TransactionRepository by demo {
                    override fun observeAll() = flow {
                        if (failed) throw IllegalStateException("[TEST] transaction lookup failed")
                        emitAll(demo.observeAll())
                    }
                }
                val model: ScreenModel = when (editor) {
                    "transaction" -> EditorModel(demo, 0, ledger = ledger, apps = DemoAllowList(),
                        computeDispatcher = StandardTestDispatcher(testScheduler))
                    "bill" -> BillEditorModel(DemoBills(), ledger, 0)
                    else -> DebtEditorModel(DemoDebts(), transactions, 0)
                }
                try {
                    runCurrent()
                    assertTrue(model.readState.value.failed, editor)
                    when (model) {
                        is EditorModel -> model.edit(title = "[TEST] unsaved")
                        is BillEditorModel -> model.edit(name = "[TEST] unsaved")
                        is DebtEditorModel -> model.edit(name = "[TEST] unsaved")
                    }
                    failed = false
                    model.retryRead()
                    runCurrent()
                    assertEquals(ReadState(loaded = true), model.readState.value, editor)
                    val name = when (model) {
                        is EditorModel -> model.state.value.title
                        is BillEditorModel -> model.state.value.name
                        is DebtEditorModel -> model.state.value.name
                        else -> error("unexpected model")
                    }
                    assertEquals("[TEST] unsaved", name, editor)
                } finally { model.viewModelScope.cancel(); runCurrent() }
            }
        } finally { Dispatchers.resetMain() }
    }

    @Test fun initialEditorReadCanBeRetried() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoBills()
        var failed = true
        val bills = object : ph.notifly.domain.repository.BillRepository by demo {
            override suspend fun byId(id: Long): ph.notifly.domain.model.Bill? {
                if (failed) throw IllegalStateException("[TEST] initial read failed")
                return demo.byId(id)
            }
        }
        val model = BillEditorModel(bills, DemoLedger(DemoTransactions()), 1)
        try {
            runCurrent()
            assertEquals(ReadState(failed = true), model.readState.value)
            failed = false
            model.retryRead()
            runCurrent()
            assertTrue(model.state.value.ready)
            assertEquals(ReadState(loaded = true), model.readState.value)
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun missingEditorRecordsFinishLoadingWithTheSpecificError() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions(emptyList())
        val ledger = DemoLedger(transactions)
        val bills = DemoBills()
        val debts = DemoDebts()
        try {
            val cases = listOf(
                EditorModel(transactions, 0, ledger = ledger, apps = DemoAllowList(), draftId = Long.MAX_VALUE) to "Draft no longer exists.",
                EditorModel(transactions, 0, ledger = ledger, apps = DemoAllowList(), bills = bills, billId = Long.MAX_VALUE) to "Bill no longer exists.",
                EditorModel(transactions, 0, ledger = ledger, apps = DemoAllowList(), debts = debts, payingDebtId = Long.MAX_VALUE) to "Debt no longer exists.",
                BillEditorModel(bills, ledger, Long.MAX_VALUE) to "Bill no longer exists.",
                DebtEditorModel(debts, transactions, Long.MAX_VALUE) to "Debt no longer exists.",
            )
            try {
                runCurrent()
                for ((model, expected) in cases) {
                    assertEquals(ReadState(loaded = true), model.readState.value, expected)
                    val error = when (model) {
                        is EditorModel -> model.state.value.error
                        is BillEditorModel -> model.state.value.error
                        is DebtEditorModel -> model.state.value.error
                        else -> error("unexpected model")
                    }
                    assertEquals(expected, error)
                }
            } finally { cases.forEach { it.first.viewModelScope.cancel() }; runCurrent() }
        } finally { Dispatchers.resetMain() }
    }
}
