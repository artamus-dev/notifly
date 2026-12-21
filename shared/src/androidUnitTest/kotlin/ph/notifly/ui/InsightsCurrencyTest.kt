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
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class InsightsCurrencyTest {
    private fun store() = object : DataStore<Preferences> {
        val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private fun row(title: String, account: Long, minor: Long, currency: String = "PHP", type: TransactionType = TransactionType.EXPENSE) =
        Transaction(title = "[TEST] $title", amountMinor = minor, currency = currency, type = type, status = TransactionStatus.CONFIRMED,
            category = "Food", occurredAt = kotlin.time.Clock.System.now(), sourceApp = null, captureId = null, accountId = account)

    @Test fun insightsReportOneCurrencyAtATimeAndHomeKeepsThePesoHeadline() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions(emptyList())
        val ledger = DemoLedger(transactions)
        transactions.upsert(row("peso spend", 1, 1_000))
        transactions.upsert(row("peso pay", 1, 9_000, type = TransactionType.INCOME))
        val prefs = AppPreferences(store())
        val insights = InsightsModel(transactions, prefs, ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
        val home = HomeModel(transactions, DemoAllowList(), prefs, ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
        val observers = listOf(insights.state, home.state).map { flow -> backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect() } }
        try {
            runCurrent()
            val pesoNet = home.state.value.net
            val dollarId = ledger.saveAccount(Account(0, "[TEST] Dollar", AccountType.WALLET, currency = "USD"))
            transactions.upsert(row("usd spend", dollarId, 2_500, "USD"))
            transactions.upsert(row("usd pay", dollarId, 80_000, "USD", TransactionType.INCOME))
            runCurrent()
            var s = insights.state.value
            assertEquals("PHP", s.currency)
            assertEquals(listOf("USD"), s.otherCurrencies)
            assertEquals(1_000L, s.selected!!.current.spent)
            assertEquals(9_000L, s.selected!!.current.income)
            assertNotNull(s.month)
            assertTrue(s.accounts.all { it.account.currency == "PHP" })

            insights.selectCurrency("USD")
            runCurrent()
            s = insights.state.value
            assertEquals("USD", s.currency)
            assertEquals(2_500L, s.selected!!.current.spent)
            assertEquals(80_000L, s.selected!!.current.income)
            assertNull(s.month)
            // Budget limits are in pesos, so no budget figure is shown against dollar spending.
            assertNull(s.budget)
            assertTrue(s.categoryBudgets.isEmpty() && s.groupBudgets.isEmpty() && s.categoryCarry.isEmpty())
            // The demo ledger already holds a dollar account, so this one is listed beside it.
            assertTrue(dollarId in s.accounts.map { it.account.id })
            assertTrue(s.accounts.all { it.account.currency == "USD" })
            assertEquals(77_500L, s.accounts.single { it.account.id == dollarId }.estimate)

            insights.selectCurrency("EUR")
            runCurrent()
            assertEquals("PHP", insights.state.value.currency)

            val homeState = home.state.value
            assertEquals(pesoNet, homeState.net)
            assertEquals(listOf("USD" to 77_500L), homeState.otherCurrencies)
        } finally {
            observers.forEach { it.cancel() }
            insights.viewModelScope.cancel(); home.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }
}
