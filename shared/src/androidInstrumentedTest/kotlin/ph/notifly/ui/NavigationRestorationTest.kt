package ph.notifly.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.repository.*

@RunWith(AndroidJUnit4::class)
class NavigationRestorationTest {
    @get:Rule val compose = createAndroidComposeRule<FoldableTestActivity>()
    /** A test that recreates its activity can leave its Koin, and so its preferences, running. */
    @Before fun stopLeftoverKoin() = stopKoin()
    @After fun clearContent() { FoldableTestActivity.content = {} }

    @Test fun backStackSurvivesBackToBackRecreationWhilePreferencesLoad() {
        val state = MutableStateFlow(emptyPreferences())
        val store = object : DataStore<Preferences> {
            override val data = flow { delay(400); emitAll(state) }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val preferences = AppPreferences(store)
        runBlocking { preferences.completeOnboarding() }
        val data = DemoDataModel.Data(123)
        val dependencies = module {
            single { preferences }
            single<TransactionRepository> { data.transactions }
            single<AllowListRepository> { data.apps }
            single<LedgerRepository> { data.ledger }
            single<GoalRepository> { data.goals }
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
        FoldableTestActivity.content = {
            KoinApplication(application = { modules(dependencies) }) { NotiflyApp(animationsEnabled = false) }
        }
        val bills = hasContentDescription("Bills", substring = true) and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(bills).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(bills).onFirst().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Calendar").fetchSemanticsNodes().isNotEmpty() }

        compose.activityRule.scenario.recreate()
        compose.activityRule.scenario.recreate()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Calendar").fetchSemanticsNodes().isNotEmpty() }
    }
}
