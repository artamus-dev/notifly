package ph.notifly.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.Density
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.ReconciliationRepository
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class ReconciliationUiTest {
    @get:Rule val compose = createComposeRule()

    private fun verify(dark: Boolean, fontScale: Float, restore: Boolean = false) {
        val account = Account(1, "[TEST] Statement wallet", AccountType.WALLET, balanceMinor = 100_000)
        val row = Transaction(1, "[TEST] Confirmed expense", 1000, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(),
            sourceApp = null, captureId = null, accountId = 1)
        val pending = row.copy(id = 2, title = "[TEST] In review expense", status = TransactionStatus.NEEDS_REVIEW)
        val transactions = DemoTransactions(listOf(row, pending))
        val ledger = object : LedgerRepository by DemoLedger(transactions) {
            override fun observeAccounts() = flowOf(listOf(account))
        }
        val records = MutableStateFlow<List<ReconciliationRecord>>(emptyList())
        val repository = object : ReconciliationRepository {
            override fun observeAll() = records
            override suspend fun save(expected: ReconciliationRecord): Long {
                records.value = listOf(expected.copy(id = 1))
                return 1
            }
        }
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val model = ReconciliationModel(1, repository, transactions, ledger, AppPreferences(store))
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { ReconciliationScreen(model) {} }
                }
            }
        }
        compose.waitUntil(10_000) { model.state.value.loaded }
        compose.onNode(hasSetTextAction()).performTextInput("990")
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Match [TEST] Confirmed expense to statement"))
        compose.onNodeWithContentDescription("Match [TEST] Confirmed expense to statement").performScrollTo().performClick()
        if (restore) {
            restoration.emulateSavedInstanceStateRestore()
            compose.onNodeWithContentDescription("Match [TEST] Confirmed expense to statement").assertIsOff().performClick()
        }
        compose.onNodeWithText("Save reconciliation").performClick()
        compose.onNodeWithText("Save reconciliation?").assertIsDisplayed()
        compose.onNodeWithText("Save", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { records.value.isNotEmpty() }
        assertTrue(records.value.single().reconciled)
        assertEquals(setOf(1L), records.value.single().matchedIds)
        assertEquals(99_000, records.value.single().ledgerMinor)
        assertEquals(TransactionStatus.NEEDS_REVIEW, model.state.value.rows.first { it.id == 2L }.status)
        assertEquals(100_000, model.state.value.account!!.balanceMinor)
    }

    @Test fun manualMatchingSavesWithoutConfirmingReviewRows() = verify(false, 1f)
    @Test fun restoredSelectionsRequireRematching() = verify(false, 1f, restore = true)
    @Test fun darkLargeTextKeepsMatchingAndSaveAccessible() = verify(true, 1.5f)

    private fun verifyChangedEvidence(restore: Boolean, openConfirmation: Boolean = false,
        change: (Transaction, Transaction) -> List<Transaction>) {
        val account = Account(1, "[TEST] Wallet", AccountType.WALLET, balanceMinor = 100_000)
        val first = Transaction(1, "[TEST] First", 1000, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(),
            sourceApp = null, captureId = null, accountId = 1)
        val second = first.copy(id = 2, title = "[TEST] Second", amountMinor = 2000)
        val transactions = DemoTransactions(listOf(first, second))
        val ledger = object : LedgerRepository by DemoLedger(transactions) {
            override fun observeAccounts() = flowOf(listOf(account))
        }
        val records = MutableStateFlow<List<ReconciliationRecord>>(emptyList())
        val repository = object : ReconciliationRepository {
            override fun observeAll() = records
            override suspend fun save(expected: ReconciliationRecord): Long {
                records.value = listOf(expected.copy(id = 1))
                return 1
            }
        }
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val model = ReconciliationModel(1, repository, transactions, ledger, AppPreferences(store))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { NotiflyTheme { ReconciliationScreen(model) {} } }
        compose.waitUntil(10_000) { model.state.value.loaded }
        compose.onNode(hasSetTextAction()).performTextInput("970")
        listOf(first, second).forEach { row ->
            val description = "Match ${row.title} to statement"
            compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription(description))
            compose.onNodeWithContentDescription(description).performClick()
        }
        compose.onNodeWithText("Save reconciliation").assertExists()
        if (openConfirmation) {
            compose.onNodeWithText("Save reconciliation").performClick()
            compose.onNodeWithText("Save reconciliation?").assertIsDisplayed()
        }
        runBlocking { change(first, second).forEach { transactions.upsert(it) } }
        compose.waitUntil(10_000) { change(first, second).all { changed -> model.state.value.rows.any { it == changed } } }
        if (openConfirmation) compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Save reconciliation?").fetchSemanticsNodes().isEmpty()
        }
        if (restore) restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Save reconciliation").assertDoesNotExist()
        compose.onNodeWithContentDescription("Match [TEST] Second to statement").assertIsOff()
        compose.onNodeWithText("Save unresolved comparison").assertExists()
        assertTrue(records.value.isEmpty())
        val eligible = model.state.value.rows.filter { it.accountId == 1L && it.status == TransactionStatus.CONFIRMED }
        compose.onNodeWithText("0 of ${eligible.size} matched · ${model.state.value.rows.count { it.accountId == 1L && it.status == TransactionStatus.NEEDS_REVIEW }} in review, not counted").assertExists()
        if (eligible.size == 2) {
            eligible.forEach { row ->
                val description = "Match ${row.title} to statement"
                compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription(description))
                compose.onNodeWithContentDescription(description).assertIsOff().performClick()
            }
            compose.onNodeWithText("Save reconciliation").assertExists()
        }
    }

    @Test fun offsettingAmountEditsInvalidateLiveMatches() = verifyChangedEvidence(false) { a, b ->
        listOf(a.copy(amountMinor = 1500), b.copy(amountMinor = 1500))
    }
    @Test fun dateEditInvalidatesRestoredMatches() = verifyChangedEvidence(true) { a, _ ->
        listOf(a.copy(occurredAt = a.occurredAt - 1.days))
    }
    @Test fun accountReassignmentInvalidatesMatches() = verifyChangedEvidence(false) { a, _ ->
        listOf(a.copy(accountId = 2))
    }
    @Test fun statusChangeInvalidatesRestoredMatches() = verifyChangedEvidence(true) { a, _ ->
        listOf(a.copy(status = TransactionStatus.NEEDS_REVIEW))
    }
    @Test fun changedEvidenceDismissesConfirmationWithoutSaving() = verifyChangedEvidence(false, openConfirmation = true) { a, _ ->
        listOf(a.copy(amountMinor = 1500), a.copy(id = 2, title = "[TEST] Second", amountMinor = 1500))
    }
}
