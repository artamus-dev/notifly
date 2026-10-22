package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import ph.notifly.data.catalog.StaticAppCatalog
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.FakeAllowListRepository
import kotlin.test.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AccountRoutingRecoveryTest {
    private val packageName = "ph.test.routing"
    private val catalogApp = CatalogApp(packageName, "Routing Bank", listOf(CatalogAccount(AccountType.WALLET, "Wallet")))

    @Test fun matchingCatalogRowLinksOnlyAfterExplicitAccountSelection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions(emptyList())
        val ledger = DemoLedger(transactions)
        ledger.observeAccounts().value = emptyList()
        val existing = Account(name = "Wallet", type = AccountType.WALLET, linkedApps = setOf("other.app"), primaryApps = setOf("other.app"))
        val existingId = ledger.saveAccount(existing)
        val allowList = FakeAllowListRepository().apply { seed(AllowedApp(packageName, "Routing Bank", "Bank", listening = true, finance = true)) }
        val savedState = SavedStateHandle()
        var model = AccountSetupModel(StaticAppCatalog(listOf(catalogApp)), ledger, allowList, setOf(packageName), savedState)
        var collector = launch { model.state.collect {} }
        try {
            runCurrent()
            val row = model.state.value.groups.single().rows.single()
            assertFalse(row.added)
            assertFalse(row.checked)
            assertEquals(listOf(existingId), row.existing.map { it.id })

            model.linkExisting(catalogApp, row.account, existingId)
            runCurrent()
            assertTrue(model.state.value.groups.single().rows.single().checked)
            collector.cancel(); model.viewModelScope.cancel(); runCurrent()
            model = AccountSetupModel(StaticAppCatalog(listOf(catalogApp)), ledger, allowList, setOf(packageName), savedState)
            collector = launch { model.state.collect {} }
            runCurrent()
            assertEquals(existingId, model.state.value.groups.single().rows.single().selectedId)
            var done = false
            model.create { done = true }
            runCurrent()

            val saved = ledger.observeAccounts().value.single()
            assertTrue(done)
            assertEquals(setOf("other.app", packageName), saved.linkedApps)
            assertEquals(setOf("other.app"), saved.primaryApps)
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun createSkipAndLinkChoicesSurviveModelRecreationAndCreateNewCanBeChosen() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        ledger.saveAccount(Account(name = "My wallet", type = AccountType.WALLET))
        val allowList = FakeAllowListRepository().apply { seed(AllowedApp(packageName, "Routing Bank", "Bank", listening = true, finance = true)) }
        val saved = SavedStateHandle()
        var model = AccountSetupModel(StaticAppCatalog(listOf(catalogApp)), ledger, allowList, setOf(packageName), saved)
        var collector = launch { model.state.collect {} }
        try {
            runCurrent()
            val row = model.state.value.groups.single().rows.single()
            assertEquals("SKIP", row.choice)
            assertEquals(listOf(AccountType.WALLET), row.existing.map { it.type }.distinct())
            model.skip(catalogApp, row.account)
            collector.cancel(); model.viewModelScope.cancel(); runCurrent()
            model = AccountSetupModel(StaticAppCatalog(listOf(catalogApp)), ledger, allowList, setOf(packageName), saved)
            collector = launch { model.state.collect {} }
            runCurrent()
            assertEquals("SKIP", model.state.value.groups.single().rows.single().choice)
            val restoredRow = model.state.value.groups.single().rows.single()
            model.createNew(catalogApp, restoredRow.account)
            runCurrent()
            assertEquals("CREATE", model.state.value.groups.single().rows.single().choice)
            collector.cancel(); model.viewModelScope.cancel(); runCurrent()

            model = AccountSetupModel(StaticAppCatalog(listOf(catalogApp)), ledger, allowList, setOf(packageName), saved)
            collector = launch { model.state.collect {} }
            runCurrent()
            assertEquals("CREATE", model.state.value.groups.single().rows.single().choice)
            model.create { }
            runCurrent()
            assertTrue(ledger.observeAccounts().value.any { it.name == "Wallet" })
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun explicitlyCreatingDuplicateCatalogNameUsesNextAvailableNumberedName() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        ledger.saveAccount(Account(name = "Wallet", type = AccountType.WALLET))
        ledger.saveAccount(Account(name = "Wallet (2)", type = AccountType.WALLET))
        val allowList = FakeAllowListRepository().apply { seed(AllowedApp(packageName, "Routing Bank", "Bank", listening = true, finance = true)) }
        val model = AccountSetupModel(StaticAppCatalog(listOf(catalogApp)), ledger, allowList, setOf(packageName))
        val collector = launch { model.state.collect {} }
        try {
            runCurrent()
            val row = model.state.value.groups.single().rows.single()
            assertEquals("SKIP", row.choice)
            assertFalse(row.checked)
            model.createNew(catalogApp, row.account)
            runCurrent()
            assertEquals("CREATE", model.state.value.groups.single().rows.single().choice)
            assertEquals("Wallet (3)", model.state.value.groups.single().rows.single().newName)
            model.create { }
            runCurrent()
            assertTrue(ledger.observeAccounts().value.any { it.name == "Wallet (3)" })
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun linkingThenCreatingDoesNotSilentlyPromoteEitherAccount() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        val existingId = ledger.saveAccount(Account(name = "Personal wallet", type = AccountType.WALLET))
        val app = CatalogApp(packageName, "Routing Bank", listOf(
            CatalogAccount(AccountType.WALLET, "Wallet"), CatalogAccount(AccountType.BANK, "Bank account")))
        val allowList = FakeAllowListRepository().apply { seed(AllowedApp(packageName, "Routing Bank", "Bank", listening = true, finance = true)) }
        val model = AccountSetupModel(StaticAppCatalog(listOf(app)), ledger, allowList, setOf(packageName))
        val collector = launch { model.state.collect {} }
        try {
            runCurrent()
            val rows = model.state.value.groups.single().rows
            model.linkExisting(app, rows.first().account, existingId)
            model.createNew(app, rows.last().account)
            model.create { }
            runCurrent()
            val accounts = ledger.observeAccounts().value
            assertTrue(accounts.all { packageName !in it.primaryApps })
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.withSetup(
        ledger: DemoLedger, app: CatalogApp, block: suspend (AccountSetupModel) -> Unit,
    ) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val allowList = FakeAllowListRepository().apply { seed(AllowedApp(packageName, "Routing Bank", "Bank", listening = true, finance = true)) }
        val model = AccountSetupModel(StaticAppCatalog(listOf(app)), ledger, allowList, setOf(packageName))
        val collector = launch { model.state.collect {} }
        try {
            runCurrent()
            block(model)
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun linkingOnlyKeepsTheOriginalCatchAllAccount() = runTest {
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        val bankId = ledger.saveAccount(Account(name = "Bank", type = AccountType.BANK, linkedApps = setOf(packageName)))
        val walletId = ledger.saveAccount(Account(name = "Wallet", type = AccountType.WALLET))
        val app = CatalogApp(packageName, "Routing Bank", listOf(
            CatalogAccount(AccountType.BANK, "Bank"), CatalogAccount(AccountType.WALLET, "Wallet")))
        withSetup(ledger, app) { model ->
            model.linkExisting(app, app.accounts.last(), walletId)
            model.create { }
            runCurrent()
            val accounts = ledger.observeAccounts().value
            assertEquals(bankId, accounts.defaultFor(packageName)?.id)
            assertEquals(bankId, resolveAccount(accounts, packageName, "Received PHP 100.00")?.id)
        }
    }

    @Test fun linkingAndCreatingKeepsTheOriginalCatchAllAccount() = runTest {
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        val bankId = ledger.saveAccount(Account(name = "Bank", type = AccountType.BANK, linkedApps = setOf(packageName)))
        val walletId = ledger.saveAccount(Account(name = "Wallet", type = AccountType.WALLET))
        val app = CatalogApp(packageName, "Routing Bank", listOf(
            CatalogAccount(AccountType.BANK, "Bank"), CatalogAccount(AccountType.WALLET, "Wallet"), CatalogAccount(AccountType.CARD, "Card")))
        withSetup(ledger, app) { model ->
            model.linkExisting(app, app.accounts[1], walletId)
            model.createNew(app, app.accounts[2])
            model.create { }
            runCurrent()
            val accounts = ledger.observeAccounts().value
            assertEquals(bankId, accounts.defaultFor(packageName)?.id)
        }
    }

    @Test fun staleLinkSelectionIsSkippedInsteadOfBlockingSave() = runTest {
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        val walletId = ledger.saveAccount(Account(name = "Wallet", type = AccountType.WALLET))
        val app = CatalogApp(packageName, "Routing Bank", listOf(
            CatalogAccount(AccountType.WALLET, "Wallet"), CatalogAccount(AccountType.BANK, "Bank account")))
        withSetup(ledger, app) { model ->
            model.linkExisting(app, app.accounts.first(), walletId)
            model.createNew(app, app.accounts.last())
            ledger.saveAccount(ledger.observeAccounts().value.single().copy(archived = true))
            runCurrent()
            var done = false
            model.create { done = true }
            runCurrent()
            assertTrue(done)
            val linked = ledger.observeAccounts().value.filter { !it.archived && packageName in it.linkedApps }
            assertEquals(listOf(AccountType.BANK), linked.map { it.type })
        }
    }

    @Test fun onlyActiveAccountsOfTheCatalogTypeAreLinkCandidates() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        ledger.saveAccount(Account(name = "Wallet", type = AccountType.BANK))
        ledger.saveAccount(Account(name = "Old wallet", type = AccountType.WALLET, archived = true))
        val allowList = FakeAllowListRepository().apply { seed(AllowedApp(packageName, "Routing Bank", "Bank", listening = true, finance = true)) }
        val model = AccountSetupModel(StaticAppCatalog(listOf(catalogApp)), ledger, allowList, setOf(packageName))
        val collector = launch { model.state.collect {} }
        try {
            runCurrent()
            val row = model.state.value.groups.single().rows.single()
            assertTrue(row.existing.isEmpty())
            assertEquals("CREATE", row.choice)
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun linkingSameAccountForTwoAppsMergesLatestLinks() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        val accountId = ledger.saveAccount(Account(name = "Personal wallet", type = AccountType.WALLET, linkedApps = setOf("other.app"), primaryApps = setOf("other.app")))
        val appA = CatalogApp("ph.test.a", "Bank A", listOf(CatalogAccount(AccountType.WALLET, "Wallet A")))
        val appB = CatalogApp("ph.test.b", "Bank B", listOf(CatalogAccount(AccountType.WALLET, "Wallet B")))
        val allowList = FakeAllowListRepository().apply {
            seed(AllowedApp(appA.packageName, appA.label, "Bank", listening = true, finance = true))
            seed(AllowedApp(appB.packageName, appB.label, "Bank", listening = true, finance = true))
        }
        val model = AccountSetupModel(StaticAppCatalog(listOf(appA, appB)), ledger, allowList, setOf(appA.packageName, appB.packageName))
        val collector = launch { model.state.collect {} }
        try {
            runCurrent()
            model.linkExisting(appA, appA.accounts.single(), accountId)
            model.linkExisting(appB, appB.accounts.single(), accountId)
            model.create { }
            runCurrent()
            val saved = ledger.observeAccounts().value.single()
            assertEquals(setOf("other.app", appA.packageName, appB.packageName), saved.linkedApps)
            assertEquals(setOf("other.app"), saved.primaryApps)
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun reassigningPrimaryClearsOnlyThatAppsPreviousAccount() = runTest {
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        ledger.observeAccounts().value = emptyList()
        val firstId = ledger.saveAccount(Account(name = "First", type = AccountType.WALLET,
            linkedApps = setOf("bank.a", "bank.b"), primaryApps = setOf("bank.a", "bank.b")))
        val secondId = ledger.saveAccount(Account(name = "Second", type = AccountType.WALLET,
            linkedApps = setOf("bank.a"), primaryApps = setOf("bank.a")))
        val first = ledger.observeAccounts().value.single { it.id == firstId }
        assertEquals(setOf("bank.b"), first.primaryApps)
        assertEquals(setOf("bank.a"), ledger.observeAccounts().value.single { it.id == secondId }.primaryApps)
    }

    @Test fun failedLedgerReadIsReportedWithoutReplacingLoadedSettingsData() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoLedger(DemoTransactions(emptyList()))
        var attempts = 0
        val flaky = object : ph.notifly.domain.repository.LedgerRepository by demo {
            override fun observeAccounts() = flow<List<Account>> {
                attempts++
                emit(demo.observeAccounts().first())
                if (attempts == 1) throw IllegalStateException("read failed")
            }
        }
        val model = LedgerSettingsModel(flaky, FakeAllowListRepository())
        val collector = launch { model.state.collect {} }
        try {
            runCurrent()
            assertTrue(model.state.value.loaded)
            assertEquals(ReadState(failed = true, loaded = true), model.readState.value)
            model.retryRead()
            runCurrent()
            assertEquals(ReadState(failed = false, loaded = true), model.readState.value)
            assertTrue(model.state.value.loaded)
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }

    @Test fun failedInitialLedgerReadShowsFailureUntilRetryLoadsEmptyData() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoLedger(DemoTransactions(emptyList()))
        var attempts = 0
        val flaky = object : ph.notifly.domain.repository.LedgerRepository by demo {
            override fun observeAccounts() = flow<List<Account>> {
                attempts++
                if (attempts == 1) throw IllegalStateException("read failed")
                emit(emptyList())
            }
        }
        val model = LedgerSettingsModel(flaky, FakeAllowListRepository())
        val collector = launch { model.state.collect {} }
        try {
            runCurrent()
            assertFalse(model.state.value.loaded, "a failed read must not look like an empty ledger")
            assertEquals(ReadState(failed = true, loaded = false), model.readState.value)

            model.retryRead()
            runCurrent()
            assertTrue(model.state.value.loaded)
            assertTrue(model.state.value.accounts.isEmpty())
            assertEquals(ReadState(failed = false, loaded = true), model.readState.value)
            assertEquals(2, attempts)
        } finally {
            collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain()
        }
    }
}
