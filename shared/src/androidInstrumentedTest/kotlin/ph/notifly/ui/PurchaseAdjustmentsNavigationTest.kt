package ph.notifly.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.*
import kotlin.time.Clock

/** Exercises purchase controls through the real app with isolated synthetic repositories. */
@RunWith(AndroidJUnit4::class)
class PurchaseAdjustmentsNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<FoldableTestActivity>()
    @After fun clearContent() { FoldableTestActivity.content = {} }

    @Test fun purchaseCreatesIouAndRecordsCrossAccountRefund() {
        val purchase = Transaction(1, "[TEST] Shared purchase", 10_000, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(),
            sourceApp = null, captureId = null, accountId = 1)
        val debts = DemoDebts()
        val transactions = DemoTransactions(listOf(purchase), debts = debts)
        launch(transactions, debts)
        val tab = hasContentDescription("Transactions") and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(tab).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(tab).onFirst().performClick()
        val row = hasContentDescription(purchase.title, substring = true) and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(row).onFirst().performClick()
        scrollTo("Create shared expense IOU")
        compose.onNodeWithText("Create shared expense IOU").performClick()
        compose.onNodeWithText("Person").performTextInput("[TEST] Friend")
        compose.onNodeWithText("Their share").performTextInput("40.00")
        compose.onNodeWithText("Create IOU").performClick()
        compose.waitUntil(5_000) { runBlocking { transactions.observePurchaseShares().first().size == 1 } }
        val share = runBlocking { transactions.observePurchaseShares().first().single() }
        assertEquals(4_000L, share.shareMinor)
        assertEquals(1, runBlocking { transactions.observeAll().first().size })
        assertEquals("[TEST] Friend", runBlocking { debts.byId(share.debtId) }!!.counterparty)

        scrollTo("Record refund")
        // The IOU dialog and its keyboard may still be closing, so a tap here can miss.
        compose.onAllNodesWithText("Record refund").onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Choose an account").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Choose an account").performClick()
        compose.onNodeWithText("Maya wallet").performClick()
        // Fields can start below the fold on compact devices and large fonts.
        scrollTo("Your share")
        compose.onNodeWithText("Your share").performTextInput("12.34")
        scrollTo("Friend's share")
        compose.onNodeWithText("Friend's share").performTextReplacement("5.67")
        compose.onAllNodesWithText("Record refund").onLast().performClick()
        compose.waitUntil(5_000) { runBlocking { transactions.observePurchaseRefunds().first().size == 1 } }
        val refund = runBlocking { transactions.observePurchaseRefunds().first().single() }
        val receipt = runBlocking { transactions.byId(refund.refundTransactionId) }!!
        assertEquals(1L, refund.purchaseId)
        assertEquals(1_234L, refund.personalMinor)
        assertEquals(567L, refund.friendMinor)
        assertEquals(1_801L, receipt.amountMinor)
        assertEquals(2L, receipt.accountId)
        assertEquals(TransactionType.INCOME, receipt.type)
        assertEquals(TransactionStatus.CONFIRMED, receipt.status)
        assertEquals(Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date,
            receipt.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Unlink refund").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun scrollTo(text: String) {
        compose.waitUntil(5_000) { runCatching {
            compose.onNodeWithText(text).performScrollTo()
        }.isSuccess || compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun launch(transactions: DemoTransactions, debts: DemoDebts) {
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
            single<CardStatementRepository> { DemoCardStatements() }
            single<ph.notifly.domain.repository.SpendableRepository> { DemoSpendable() }
            single<PlannerRepository> { DemoPlanner() }
            single<CaptureRepository> { DemoCaptures() }
            single<BillRepository> { bills }
            single<DebtRepository> { debts }
            single<AppCatalogRepository> { ph.notifly.data.catalog.StaticAppCatalog() }
            single<MerchantRuleRepository> { DemoMerchantRules() }
            single<ph.notifly.domain.repository.NotificationTemplateRepository> { DemoNotificationTemplates() }
        }
        val fixture = koinApplication { modules(dependencies) }
        FoldableTestActivity.content = {
            DisposableEffect(fixture) { onDispose { fixture.close() } }
            KoinIsolatedContext(fixture) { NotiflyApp(animationsEnabled = false) }
        }
    }
}
