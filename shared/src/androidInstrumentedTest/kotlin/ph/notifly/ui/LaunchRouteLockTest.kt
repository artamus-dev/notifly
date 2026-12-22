package ph.notifly.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.repository.*

@RunWith(AndroidJUnit4::class)
class LaunchRouteLockTest {
    @get:Rule val compose = createAndroidComposeRule<FoldableTestActivity>()
    /** A test that recreates its activity can leave its Koin, and so its preferences, running. */
    @Before fun stopLeftoverKoin() = stopKoin()
    @After fun clearContent() { FoldableTestActivity.content = {} }

    @Test fun routeWaitsForUnlockAndOpensOnce() {
        val preferences = AppPreferences.inMemory()
        runBlocking { preferences.completeOnboarding(); preferences.setPin("123456") }
        val data = DemoDataModel.Data(202)
        val dependencies = module {
            single { preferences }
            single<TransactionRepository> { data.transactions }
            single<AllowListRepository> { data.apps }
            single<LedgerRepository> { data.ledger }
            single<GoalRepository> { data.goals }
            single<PlannerRepository> { data.planner }
            single<CaptureRepository> { data.captures }
            single<BillRepository> { data.bills }
            single<DebtRepository> { data.debts }
            single<CardStatementRepository> { data.cardStatements }
            single<SpendableRepository> { data.spendable }
            single<AppCatalogRepository> { ph.notifly.data.catalog.StaticAppCatalog() }
            single<MerchantRuleRepository> { DemoMerchantRules() }
            single<NotificationTemplateRepository> { DemoNotificationTemplates() }
        }
        var route by mutableStateOf<String?>("edit/0")
        var handled by mutableIntStateOf(0)
        FoldableTestActivity.content = {
            KoinApplication(application = { modules(dependencies) }) {
                NotiflyApp(launchRoute = route, onLaunchRouteHandled = { route = null; handled++ }, animationsEnabled = false)
            }
        }
        awaitLock()
        compose.runOnIdle { Assert.assertEquals(0, handled) }
        unlock()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Save favorite").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Add transaction").assertExists()

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitLock()
        unlock()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Save favorite").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { Assert.assertEquals(1, handled) }
    }

    private fun awaitLock() = compose.waitUntil(10_000) { compose.onAllNodesWithText("Unlock Notifly").fetchSemanticsNodes().isNotEmpty() }
    private fun unlock() = "123456".forEach { compose.onNode(hasText(it.toString()) and hasClickAction()).performScrollTo().performClick() }
}
