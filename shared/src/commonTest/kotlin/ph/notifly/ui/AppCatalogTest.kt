package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import ph.notifly.data.catalog.StaticAppCatalog
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.FakeAllowListRepository
import kotlin.test.*

private const val PKG = "ph.test.bank"
private val bank = CatalogApp(PKG, "Test Bank", listOf(
    CatalogAccount(AccountType.WALLET, "Test Wallet", primary = true),
    CatalogAccount(AccountType.BANK, "Test Savings"),
    CatalogAccount(AccountType.CARD, "Test Credit")))

class MissingAccountsTest {
    private fun account(name: String, type: AccountType, archived: Boolean = false, linked: Boolean = true) =
        Account(1, name, type, archived = archived, linkedApps = if (linked) setOf(PKG) else emptySet())

    @Test fun linkedAccountOfTheSameTypeCountsAsPresent() {
        val missing = missingAccounts(bank, listOf(account("My e-wallet", AccountType.WALLET)))
        assertEquals(listOf(AccountType.BANK, AccountType.CARD), missing.map { it.type })
    }

    @Test fun nameCollisionCountsAsPresentEvenWhenUnlinkedOrOfAnotherType() {
        val missing = missingAccounts(bank, listOf(account("  test savings ", AccountType.WALLET, linked = false)))
        assertEquals(listOf(AccountType.WALLET, AccountType.CARD), missing.map { it.type })
    }

    @Test fun archivedLinkedAccountDoesNotCount() {
        assertEquals(3, missingAccounts(bank, listOf(account("Old", AccountType.WALLET, archived = true))).size)
    }

    @Test fun recommendedAppsOfferNothing() {
        assertFalse(CatalogApp("ph.test.shop", "Shop").finance)
        assertTrue(missingAccounts(CatalogApp("ph.test.shop", "Shop"), emptyList()).isEmpty())
    }
}

class PrimaryFallbackTest {
    private val wallet = Account(1, "Test Wallet", AccountType.WALLET, linkedApps = setOf(PKG), primaryApps = setOf(PKG))
    private val savings = Account(2, "Test Savings", AccountType.BANK, lastFour = "1234", linkedApps = setOf(PKG))
    private val credit = Account(3, "Test Credit", AccountType.CARD, lastFour = "5678", linkedApps = setOf(PKG))
    private val all = listOf(wallet, savings, credit)

    @Test fun noIdentifierGoesToThePrimary() = assertEquals(wallet, resolveAccount(all, PKG, "You paid PHP 10"))
    @Test fun lastFourGoesToThatAccount() = assertEquals(savings, resolveAccount(all, PKG, "Account ending 1234 debited PHP 10"))
    @Test fun contradictoryLastFourBlocksTheFallback() = assertNull(resolveAccount(all, PKG, "Card ending 9999 charged PHP 10"))
    @Test fun nameMatchBeatsThePrimary() = assertEquals(savings, resolveAccount(all, PKG, "Test Savings received PHP 10"))
    @Test fun noPrimaryAmongSeveralStaysUnresolved() =
        assertNull(resolveAccount(all.map { it.copy(primaryApps = emptySet()) }, PKG, "You paid PHP 10"))
    @Test fun singleLinkedAccountStillCatchesEverything() {
        val only = wallet.copy(primaryApps = emptySet())
        assertEquals(only, resolveAccount(listOf(only), PKG, "You paid PHP 10"))
    }
    @Test fun archivedPrimaryIsNotACandidate() =
        assertNull(resolveAccount(listOf(wallet.copy(archived = true), savings, credit), PKG, "You paid PHP 10"))
    @Test fun transfersNeverFallBackToThePrimary() {
        val body = "You transferred PHP 10 to BPI"
        val (from, to) = resolveTransactionAccounts(all, PKG, body, TransactionType.TRANSFER, inbound = false)
        assertNull(from); assertNull(to)
        assertNull(resolveTransactionAccounts(all, PKG, body, TransactionType.TRANSFER, inbound = null).first)
        assertEquals(wallet, resolveTransactionAccounts(listOf(wallet), PKG, body, TransactionType.TRANSFER, inbound = false).first)
        assertEquals(savings, resolveTransactionAccounts(all, PKG, "Transferred PHP 10 from Test Savings to BPI", TransactionType.TRANSFER, inbound = false).first)
    }
    @Test fun primaryMustBeLinked() { assertFailsWith<IllegalArgumentException> { wallet.copy(linkedApps = emptySet()).validate() } }

    @Test fun onlyAPickTheAlertDoesNotSupportIsAPrimaryFallback() {
        assertEquals(wallet, primaryFallbackAccount(all, PKG, "You paid PHP 10"))
        assertNull(primaryFallbackAccount(all, PKG, "Account ending 1234 debited PHP 10"))
        assertNull(primaryFallbackAccount(all, PKG, "Test Savings received PHP 10"))
        assertNull(primaryFallbackAccount(all, PKG, "Card ending 9999 charged PHP 10"))
        assertNull(primaryFallbackAccount(listOf(wallet), PKG, "You paid PHP 10"))
        val card = Account(9, "[TEST] Card", AccountType.CARD, cardType = "Mastercard", lastFour = "4949")
        assertNull(primaryFallbackAccount(all + card, PKG, "Your Mastercard 4949 charged PHP 10"))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AccountSetupModelTest {
    private fun check(existing: List<Account> = emptyList(), block: suspend TestScope.(AccountSetupModel, DemoLedger) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val ledger = DemoLedger(DemoTransactions(emptyList()))
            ledger.observeAccounts().value = emptyList()
            existing.forEach { ledger.saveAccount(it) }
            val allowed = FakeAllowListRepository().apply { seed(AllowedApp(PKG, "Test Bank", "Bank", listening = true, finance = true)) }
            val model = AccountSetupModel(StaticAppCatalog(listOf(bank)), ledger, allowed, setOf(PKG))
            val collect = launch { model.state.collect {} }
            runCurrent()
            block(model, ledger)
            collect.cancel(); model.viewModelScope.cancel(); runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun missingRowsStartCheckedAndPresentOnesAreAdded() = check(listOf(Account(name = "Test Wallet", type = AccountType.WALLET, linkedApps = setOf(PKG)))) { model, _ ->
        val rows = model.state.value.groups.single().rows
        assertEquals(listOf(true, false, false), rows.map { it.added })
        assertEquals(listOf(false, true, true), rows.map { it.checked })
        assertTrue(model.state.value.pending)
    }

    @Test fun createSavesLinkedZeroBalanceAccountsAndMarksTheCatalogPrimary() = check { model, ledger ->
        var done = false
        model.create { done = true }
        runCurrent()
        assertTrue(done)
        val saved = ledger.observeAccounts().value
        assertEquals(setOf("Test Wallet", "Test Savings", "Test Credit"), saved.map { it.name }.toSet())
        assertTrue(saved.all { it.balanceMinor == 0L && it.linkedApps == setOf(PKG) })
        assertEquals(listOf("Test Wallet"), saved.filter { PKG in it.primaryApps }.map { it.name })
    }

    @Test fun uncheckedRowIsNotCreatedAndPrimaryFallsToTheFirstChecked() = check { model, ledger ->
        val app = model.state.value.groups.single().app
        model.toggle(app, app.accounts[0]); runCurrent()
        model.create {}
        runCurrent()
        val saved = ledger.observeAccounts().value
        assertEquals(setOf("Test Savings", "Test Credit"), saved.map { it.name }.toSet())
        assertEquals(listOf("Test Savings"), saved.filter { PKG in it.primaryApps }.map { it.name })
    }

    @Test fun anExistingSingleLinkedAccountBecomesThePrimary() = check(listOf(Account(name = "My Wallet", type = AccountType.WALLET, linkedApps = setOf(PKG)))) { model, ledger ->
        model.create {}
        runCurrent()
        val saved = ledger.observeAccounts().value
        assertEquals(3, saved.size)
        assertEquals(listOf("My Wallet"), saved.filter { PKG in it.primaryApps }.map { it.name })
    }

    @Test fun skipCreatesNothing() = check { model, ledger ->
        assertTrue(ledger.observeAccounts().value.isEmpty())
        assertEquals(3, model.state.value.selected)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogAllowListTest {
    private val shop = CatalogApp("ph.test.shop", "Shop")
    private fun check(block: suspend TestScope.(AllowListModel, FakeAllowListRepository) -> Unit, finance: Boolean = false) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeAllowListRepository().apply {
                seed(AllowedApp("other.app", "Aaa", "Other", false), AllowedApp("ph.test.shop", "Shop", "Other", false),
                    AllowedApp(PKG, "Test Bank", "Bank", false))
            }
            val model = AllowListModel(repository, StaticAppCatalog(listOf(bank, shop)), finance)
            val collect = launch { model.state.collect {} }
            runCurrent()
            block(model, repository)
            collect.cancel(); model.viewModelScope.cancel(); runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun suggestedAppsSortAheadOfTheRest() = check({ model, _ ->
        assertEquals(setOf(PKG, "ph.test.shop"), model.state.value.suggested.keys)
        assertEquals("other.app", model.state.value.apps.last().packageName)
    })

    @Test fun enablingACatalogFinanceAppMarksItFinanceButRecommendedAppsStayPlain() = check({ model, repository ->
        val events = mutableListOf<UiEvent>()
        val job = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch { model.events.collect { events.add(it) } }
        runCurrent()
        model.toggle(model.state.value.apps.first { it.packageName == PKG }); runCurrent()
        model.toggle(model.state.value.apps.first { it.packageName == "ph.test.shop" }); runCurrent()
        val rows = repository.observeAll().first().associateBy { it.packageName }
        assertTrue(rows.getValue(PKG).listening && rows.getValue(PKG).finance)
        assertTrue(rows.getValue("ph.test.shop").listening && !rows.getValue("ph.test.shop").finance)
        assertEquals(listOf<UiEvent>(UiEvent.Navigate("setup-accounts?apps=$PKG")), events)
        job.cancel()
    })

    @Test fun financeModeOpensSetupForACatalogFinanceApp() = check({ model, repository ->
        repository.setListening(PKG, true); runCurrent()
        val events = mutableListOf<UiEvent>()
        val job = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch { model.events.collect { events.add(it) } }
        runCurrent()
        model.toggle(model.state.value.apps.first { it.packageName == PKG }); runCurrent()
        assertEquals(listOf<UiEvent>(UiEvent.Navigate("setup-accounts?apps=$PKG")), events)
        job.cancel()
    }, finance = true)
}
