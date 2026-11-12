package ph.notifly.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.runtime.DisposableEffect
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.repository.*
import kotlin.time.Clock

/** Splits through the app's real NavHost, where the child editor replaces the source editor's route. */
@RunWith(AndroidJUnit4::class)
class SplitNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<FoldableTestActivity>()
    @After fun clearContent() { FoldableTestActivity.content = {} }

    @Test fun confirmedSplitOpensTheChildAndKeepsTheTotal() = splitThroughApp(TransactionStatus.CONFIRMED)
    @Test fun reviewSplitOpensTheChildAndKeepsTheTotal() = splitThroughApp(TransactionStatus.NEEDS_REVIEW)

    private fun splitThroughApp(status: TransactionStatus) {
        // The wide Transactions pane re-keys its editor by ID; this checks the full-screen route.
        assertTrue(compose.activity.resources.configuration.screenWidthDp < 840)
        val source = "[TEST] Split source"
        val transactions = DemoTransactions(listOf(Transaction(1, source, 10_000, type = TransactionType.EXPENSE, status = status,
            category = "Other", occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1)))
        launch(transactions)
        val tab = hasContentDescription("Transactions") and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(tab).onFirst().performClick()
        open(source)
        split("25.00")
        compose.waitUntil(5_000) { rows(transactions).size == 2 }
        val child = rows(transactions).single { it.id != 1L }.id

        // Whatever editor is now showing saves under a new title; only the child may receive it.
        if (status == TransactionStatus.CONFIRMED) {
            val edit = hasText("Edit transaction") and hasClickAction()
            compose.waitUntil(5_000) { compose.onAllNodes(edit).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodes(edit).onFirst().performClick()
        }
        val title = hasSetTextAction() and hasText(source)
        compose.waitUntil(5_000) { runCatching { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(title) }.isSuccess }
        compose.onAllNodes(title).onFirst().performTextReplacement("[TEST] Split child")
        val save = if (status == TransactionStatus.CONFIRMED) "Save transaction" else "Confirm transaction"
        compose.onAllNodesWithText(save).onFirst().performClick()
        compose.waitUntil(5_000) { rows(transactions).any { it.title == "[TEST] Split child" } }
        assertEquals(7_500L, byId(transactions, 1).amountMinor)
        assertEquals(source, byId(transactions, 1).title)
        assertEquals(status, byId(transactions, 1).status)
        assertEquals(2_500L, byId(transactions, child).amountMinor)
        assertEquals("[TEST] Split child", byId(transactions, child).title)
        assertEquals(TransactionStatus.CONFIRMED, byId(transactions, child).status)
        assertEquals(10_000L, rows(transactions).sumOf { it.amountMinor })

        // Saving returned to the list; the source reopens with its remainder and splits again exactly.
        open(source)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("75.00", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        split("10.00")
        compose.waitUntil(5_000) { rows(transactions).size == 3 }
        assertEquals(6_500L, byId(transactions, 1).amountMinor)
        assertEquals(10_000L, rows(transactions).sumOf { it.amountMinor })
        assertEquals(listOf(status), rows(transactions).filter { it.id != child }.map { it.status }.distinct())

        // Back from the second child skips the replaced source editor and lands on the list.
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("10.00", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { compose.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Split transaction").assertCountEquals(0)
        assertEquals(10_000L, rows(transactions).sumOf { it.amountMinor })
    }

    private fun open(title: String) {
        val row = hasContentDescription(title, substring = true) and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(row).onFirst().performClick()
    }

    private fun split(amount: String) {
        // The editor ignores a split until its lookups load; review forms show that through an enabled Confirm.
        compose.waitUntil(5_000) { compose.onAllNodes((hasText("Edit transaction") and hasClickAction()) or
            (hasText("Confirm transaction") and isEnabled())).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5_000) { runCatching {
            compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Split transaction")) }.isSuccess }
        compose.onAllNodesWithText("Split transaction").onFirst().performClick()
        compose.onNodeWithText("Amount to split off").performTextReplacement(amount)
        compose.onNodeWithText("Split").performClick()
    }

    private fun rows(transactions: TransactionRepository) = runBlocking { transactions.observeAll().first() }
    private fun byId(transactions: TransactionRepository, id: Long) = runBlocking { transactions.byId(id) }!!

    private fun launch(transactions: DemoTransactions) {
        val state = MutableStateFlow(emptyPreferences())
        val store = object : DataStore<Preferences> {
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val preferences = AppPreferences(store)
        runBlocking { preferences.completeOnboarding() }
        val bills = DemoBills()
        val dependencies = module {
            single { preferences }
            single<TransactionRepository> { transactions }
            single<AllowListRepository> { DemoAllowList() }
            single<LedgerRepository> { DemoLedger(transactions, bills) }
            single<GoalRepository> { DemoGoals() }
            single<PlannerRepository> { DemoPlanner() }
            single<CaptureRepository> { DemoCaptures() }
            single<BillRepository> { bills }
            single<DebtRepository> { DemoDebts() }
            single<AppCatalogRepository> { ph.notifly.data.catalog.StaticAppCatalog() }
            single<ph.notifly.domain.repository.MerchantRuleRepository> { DemoMerchantRules() }
        }
        // Each test gets its own repositories; a shared global Koin would hand the second test the first one's rows.
        val fixture = koinApplication { modules(dependencies) }
        FoldableTestActivity.content = {
            DisposableEffect(fixture) { onDispose { fixture.close() } }
            KoinIsolatedContext(fixture) { NotiflyApp(animationsEnabled = false) }
        }
    }
}
