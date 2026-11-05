package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import ph.notifly.data.catalog.StaticAppCatalog
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.domain.repository.FakeAllowListRepository
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class InstalledAppSelectionTest {
    @Test fun staleSavedAppsLeaveSelectionAndExplicitSetupWhileCatalogAndHistoricalLabelsRemain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val pkg = "ph.test.bank"
        val saved = FakeAllowListRepository().apply {
            seed(AllowedApp(pkg, "[TEST] Bank", "Bank", true, finance = true))
        }
        val packages = MutableStateFlow(setOf(pkg))
        val repository = object : AllowListRepository by saved {
            override fun observeInstalled() = combine(saved.observeAll(), packages) { apps, installed ->
                apps.filter { it.packageName in installed }
            }
        }
        val bank = CatalogApp(pkg, "[TEST] Bank", listOf(CatalogAccount(AccountType.BANK, "[TEST] Savings")))
        val recommended = CatalogApp("ph.test.recommended", "[TEST] Recommended")
        val catalog = StaticAppCatalog(listOf(bank, recommended))
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        val selection = AllowListModel(repository, catalog)
        val setup = AccountSetupModel(catalog, ledger, repository, setOf(pkg, recommended.packageName))
        val automaticSetup = AccountSetupModel(catalog, ledger, repository, null)
        val settings = LedgerSettingsModel(ledger, repository)
        val models = listOf(selection, setup, automaticSetup, settings)
        backgroundScope.launch { selection.state.collect {} }
        backgroundScope.launch { setup.state.collect {} }
        backgroundScope.launch { automaticSetup.state.collect {} }
        backgroundScope.launch { settings.state.collect {} }
        try {
            runCurrent()
            assertEquals(listOf(pkg), selection.state.value.apps.map { it.packageName })
            assertEquals(listOf(bank), setup.state.value.groups.map { it.app })
            assertEquals(listOf(bank), automaticSetup.state.value.groups.map { it.app })
            packages.value = emptySet()
            runCurrent()
            assertTrue(selection.state.value.apps.isEmpty())
            assertEquals(0, selection.state.value.checked)
            selection.search("Bank")
            testScheduler.advanceTimeBy(151)
            runCurrent()
            assertTrue(selection.state.value.suggestions.isEmpty())
            assertTrue(setup.state.value.groups.isEmpty())
            assertTrue(automaticSetup.state.value.groups.isEmpty())
            assertEquals(listOf(pkg), settings.state.value.apps.map { it.packageName })
            assertTrue(settings.state.value.installedPackages.isEmpty())
            assertEquals(listOf(bank, recommended), catalog.observe().value)
        } finally {
            models.forEach { it.viewModelScope.cancel() }
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
