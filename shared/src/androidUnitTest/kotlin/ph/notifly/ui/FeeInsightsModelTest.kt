package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class FeeInsightsModelTest {
    private fun store() = object : DataStore<Preferences> {
        val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }

    private fun row(title: String, account: Long, minor: Long, categoryId: Long, day: Int, currency: String = "PHP") =
        Transaction(title = "[TEST] $title", amountMinor = minor, currency = currency, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
            category = "[TEST] Fees", occurredAt = LocalDate(2026, 3, day).atStartOfDayIn(TimeZone.currentSystemDefault()), sourceApp = null, captureId = null,
            accountId = account, categoryId = categoryId)

    @Test fun marksDebtsCurrencyAndSpanDecideWhatIsShown() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val transactions = DemoTransactions(emptyList(), debts = debts)
        debts.transactions = transactions
        val ledger = DemoLedger(transactions)
        val fees = ledger.saveCategory(Category(name = "[TEST] Fees", type = TransactionType.EXPENSE))
        val march = LocalDate(2026, 3, 1)..LocalDate(2026, 3, 31)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val pesos = FeeInsightsModel(transactions, AppPreferences(store()), ledger, debts, march.start, march.endInclusive, computeDispatcher = dispatcher)
        val dollars = FeeInsightsModel(transactions, AppPreferences(store()), ledger, debts, march.start, march.endInclusive, "USD", dispatcher)
        val observers = listOf(pesos, dollars).map { m -> backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { m.state.collect() } }
        try {
            transactions.upsert(row("late fee", 3, 50_000, fees, 5))
            transactions.upsert(row("bank fee", 1, 2_000, fees, 20))
            transactions.upsert(row("loan payment", 1, 185_000, fees, 6))
            transactions.upsert(row("dollar fee", 5, 399, fees, 7, "USD"))
            val payment = transactions.observeAll().first().single { it.amountMinor == 185_000L }
            debts.link(1, payment.id)
            runCurrent()
            assertTrue(pesos.state.value.loaded)
            assertEquals(0L, pesos.state.value.total)

            ledger.saveCategory(ledger.observeCategories().first().single { it.id == fees }.copy(countsAsFees = true))
            runCurrent()
            var s = pesos.state.value
            assertEquals(mapOf(FeeKind.CARD to 50_000L, FeeKind.OTHER to 2_000L), s.groups.associate { it.kind to it.total })
            assertEquals(52_000L, s.total)
            assertTrue("[TEST] Fees" in s.categories)
            // Paid off, interest-free and lent debts have no planned cost to list.
            assertEquals(listOf("BPI Salary Loan" to 1_240_000L, "SLoan" to 420_000L), s.planned.map { it.name to it.extraCostMinor })

            assertEquals(399L, dollars.state.value.total)
            assertTrue(dollars.state.value.planned.isEmpty())

            pesos.select(LocalDate(2026, 3, 10)..LocalDate(2026, 3, 31))
            runCurrent()
            s = pesos.state.value
            assertEquals(2_000L, s.total)
            assertEquals(2, s.planned.size)
        } finally {
            observers.forEach { it.cancel() }
            pesos.viewModelScope.cancel(); dollars.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }
}
