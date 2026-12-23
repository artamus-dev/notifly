package ph.notifly.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.time.Clock
import org.junit.*
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.repository.*
import ph.notifly.ui.theme.NotiflyTheme

class FoldableTestActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { content() }
    }

    companion object {
        var content by mutableStateOf<@Composable () -> Unit>({})
    }
}

@RunWith(AndroidJUnit4::class)
class FoldableAdaptationTest {
    @get:Rule val compose = createAndroidComposeRule<FoldableTestActivity>()
    /** A test that recreates its activity can leave its Koin, and so its preferences, running. */
    @Before fun stopLeftoverKoin() = stopKoin()
    @After fun clearContent() { FoldableTestActivity.content = {} }

    @Test fun shortDestinationWithoutAnActionSlotKeepsItsSaveButton() {
        var saves = 0
        FoldableTestActivity.content = {
            NotiflyTheme {
                Box(Modifier.height(240.dp)) {
                    StickyActionScaffold(
                        actions = { Button(onClick = { saves++ }) { Text("Save") } },
                        topBarAction = { Button(onClick = { saves++ }) { Text("Save in bar") } },
                    ) { modifier -> Box(modifier) }
                }
            }
        }
        compose.onNodeWithText("Save").assertIsDisplayed().performClick()
        compose.onNodeWithText("Save in bar").assertDoesNotExist()
        compose.runOnIdle { Assert.assertEquals(1, saves) }
    }

    @Test fun adaptivePanesPreserveDraftsAndSelectionAcrossResizeAndRecreation() {
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val preferences = AppPreferences(store)
        runBlocking { preferences.completeOnboarding() }
        val data = DemoDataModel.Data(123)
        val paymentId = runBlocking {
            data.transactions.upsert(Transaction(title = "[TEST] payment", amountMinor = 10_000,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
                occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1))
        }
        val dependencies = module {
            single { preferences }
            single<TransactionRepository> { data.transactions }
            single<AllowListRepository> { data.apps }
            single<LedgerRepository> { data.ledger }
            single<ph.notifly.domain.repository.GoalRepository> { data.goals }
            single<ph.notifly.domain.repository.PlannerRepository> { data.planner }
            single<CaptureRepository> { data.captures }
            single<BillRepository> { data.bills }
            single<DebtRepository> { data.debts }
            single<ph.notifly.domain.repository.AppCatalogRepository> { ph.notifly.data.catalog.StaticAppCatalog() }
            single<ph.notifly.domain.repository.MerchantRuleRepository> { DemoMerchantRules() }
            single<ph.notifly.domain.repository.NotificationTemplateRepository> { DemoNotificationTemplates() }
            single<ph.notifly.domain.repository.CardStatementRepository> { DemoCardStatements() }
            single<ph.notifly.domain.repository.SpendableRepository> { DemoSpendable() }
        }
        var wide by mutableStateOf(true)
        var launchRoute by mutableStateOf("debts")
        FoldableTestActivity.content = {
            val size = DpSize(if (wide) 1200.dp else 500.dp, 800.dp)
            KoinApplication(application = { modules(dependencies) }) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size)) {
                    NotiflyApp(launchRoute = launchRoute, animationsEnabled = false)
                }
            }
        }
        compose.waitUntil { compose.onAllNodesWithText("Select a debt").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        val filter = compose.onNode(hasText("You owe") and hasClickAction())
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("You owe") and hasClickAction())
        filter.performClick()
        compose.runOnIdle { wide = false }
        filter.assertIsSelected()
        compose.runOnIdle { wide = true }
        filter.assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("SLoan"))
        compose.onNodeWithText("SLoan").performClick()
        compose.waitUntil { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().size == 2 }
        compose.onAllNodes(hasScrollToIndexAction())[1].performScrollToNode(hasText("Link existing"))
        compose.onNodeWithText("Link existing").performClick()
        compose.onAllNodes(hasScrollToIndexAction())[2].performScrollToNode(hasText("Search all history"))
        compose.onNodeWithText("Search all history").performClick()
        compose.onAllNodes(hasScrollToIndexAction())[2].performScrollToNode(hasSetTextAction())
        val search = compose.onNodeWithText("Search expenses")
        search.performTextInput("[TEST] keep this search")

        compose.runOnIdle { wide = false }
        compose.onNodeWithText("[TEST] keep this search").assertExists()
        compose.runOnIdle { wide = true }
        compose.onNodeWithText("[TEST] keep this search").assertExists()
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("[TEST] keep this search").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("[TEST] keep this search").assertExists()

        search.performTextReplacement("[TEST] payment")
        val candidate = hasText("[TEST] payment") and !hasSetTextAction()
        compose.onAllNodes(hasScrollToIndexAction())[2].performScrollToNode(candidate)
        compose.onAllNodesWithText("Link").onLast().performClick()
        compose.onNodeWithText("Amount to count").performTextReplacement("12.34")
        compose.runOnIdle { wide = false }
        compose.onNodeWithText("12.34").assertExists()
        compose.runOnIdle { wide = true }
        compose.onNodeWithText("12.34").assertExists()
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("12.34").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("12.34").assertExists()
        runBlocking {
            Assert.assertFalse(data.debts.observePayments().first().any { it.transactionId == paymentId })
            Assert.assertEquals(TransactionStatus.NEEDS_REVIEW, data.transactions.byId(paymentId)?.status)
        }

        compose.runOnIdle { launchRoute = "bills" }
        compose.waitUntil { compose.onAllNodesWithText("Calendar").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Calendar").performClick().assertIsSelected()
        compose.runOnIdle { wide = false }
        compose.onNodeWithText("Calendar").assertIsSelected()
        compose.runOnIdle { wide = true }
        compose.onNodeWithText("Calendar").assertIsSelected()
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Calendar").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Calendar").assertIsSelected()

        compose.runOnIdle { launchRoute = "transactions" }
        compose.waitUntil { compose.onAllNodesWithText("Search transactions").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction()).onFirst().performClick()
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("[TEST] filter")
        compose.runOnIdle { wide = false }
        compose.onAllNodesWithText("[TEST] filter").onFirst().assertExists()
        compose.runOnIdle { wide = true }
        compose.onAllNodesWithText("[TEST] filter").onFirst().assertExists()
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("[TEST] filter").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("[TEST] filter").onFirst().assertExists()
    }
}
