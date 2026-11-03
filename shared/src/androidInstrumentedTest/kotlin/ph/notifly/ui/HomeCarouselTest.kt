package ph.notifly.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Clock

/** The Home carousel: Goals first, to-do and note cards swiped in beside them, with accessible next/previous actions. */
@RunWith(AndroidJUnit4::class)
class HomeCarouselTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val transactions = DemoTransactions(emptyList())
    private val ledger = object : LedgerRepository by DemoLedger(transactions) {
        override fun observeDrafts() = flowOf(emptyList<CapturedDraft>())
    }
    private val prefs = AppPreferences(object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    })
    private val planner = DemoPlanner()
    private val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    private val goal = GoalStatus(Goal(1, "[TEST] Goal", 100_000, GoalPlan.BY_CONTRIBUTION, perCadenceMinor = 1_000,
        createdAt = Clock.System.now(), startedOn = today), emptyList(), null, today)

    private fun start(goals: List<GoalStatus>, goalsModel: GoalsModel? = null): HomeModel {
        runBlocking { prefs.setHideAmounts(false) }
        val home = HomeModel(transactions, DemoAllowList(), prefs, ledger)
        val model = PlannerModel(planner, transactions, ledger, prefs)
        compose.setContent { NotiflyTheme { HomeScreen(home, goals = goals, planner = model, goalsModel = goalsModel) } }
        compose.waitUntil(5_000) { model.state.value.loaded && home.state.value.loaded }
        return home
    }

    private fun clearPlanner() = runBlocking {
        listOf(1L, 2L, 3L, 4L, 5L).forEach { planner.deleteTodo(it) }; listOf(1L, 2L).forEach { planner.deleteNote(it) }
    }

    private fun carouselActions() = carousel().fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    private fun carousel() = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription) and
        SemanticsMatcher("is the carousel") { node -> node.config.getOrNull(SemanticsProperties.StateDescription)?.contains(" of ") == true })

    private fun runAction(label: String) {
        compose.waitUntil(5_000) {
            val action = carousel().fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == label }
                ?: return@waitUntil false
            compose.runOnIdle { assertTrue(action.action()) }
            true
        }
        compose.waitForIdle()
    }

    @Test fun goalsLeadAndNextCardShowsToday() {
        start(listOf(goal))
        carousel().performScrollTo()
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goals, card 1 of 5"))
        runAction("Next card")
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Today, card 2 of 5"))
        compose.onNodeWithText("Log cash spending").assertIsDisplayed()
    }

    @Test fun everyCardIsAsTallAsTheTallestWithItsFooterAtTheBottom() {
        start(listOf(goal))
        carousel().performScrollTo()
        // Today holds one to-do and This month three, yet their Add to-do footers sit at the same height.
        val footers = compose.onAllNodesWithText("Add to-do").fetchSemanticsNodes().map { it.boundsInRoot.top }
        assertEquals(3, footers.size)
        assertEquals("footers at $footers", 1, footers.distinct().size)
    }

    @Test fun theStretchedGoalsCardStillOpensItsQuickMenu() {
        start(listOf(goal), GoalsModel(DemoGoals(), ledger, prefs))
        carousel().performScrollTo()
        compose.onNodeWithText("[TEST] Goal").performClick()
        compose.onNodeWithText("Set aside").assertIsDisplayed()
    }

    @Test fun tickingATodayToDoMarksItDone() {
        start(emptyList())
        carousel().performScrollTo()
        compose.onNode(hasContentDescription("Log cash spending") and isToggleable()).assertIsOff().performClick()
        compose.waitUntil(5_000) { runBlocking { planner.todo(3) }?.doneFor != null }
        compose.onNode(hasContentDescription("Log cash spending") and isToggleable()).assertIsOn()
    }

    @Test fun withNothingPlannedTheStarterCardOffersToAdd() {
        clearPlanner()
        start(emptyList())
        compose.onNodeWithText("To-dos and notes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Add to-do").assertIsDisplayed()
        compose.onNodeWithText("See all").assertDoesNotExist()
        assertEquals(emptyList<String>(), carouselActions())
    }

    private fun leaveOnlyAnEndedToDo(): Long {
        clearPlanner()
        return runBlocking { planner.saveTodo(Todo(0, "[TEST] Last month's bill", TodoPeriod.MONTHLY, repeats = false,
            startedOn = today.minus(1, DateTimeUnit.MONTH), createdAt = Clock.System.now())) }
    }

    private fun nextRoute(model: ScreenModel) = CoroutineScope(Dispatchers.Default).async(start = CoroutineStart.UNDISPATCHED) {
        model.events.filterIsInstance<UiEvent.Navigate>().first().route
    }

    @Test fun withOnlyEndedToDosTheStarterCardStillOpensThePlanner() {
        leaveOnlyAnEndedToDo()
        val home = start(emptyList())
        val route = nextRoute(home)
        compose.onNodeWithText("See all").performScrollTo().performClick()
        assertEquals("planner", runBlocking { withTimeout(5_000) { route.await() } })
    }

    @Test fun thePlannerListsAnEndedToDoForEditing() {
        val id = leaveOnlyAnEndedToDo()
        runBlocking { prefs.setHideAmounts(false) }
        val model = PlannerModel(planner, transactions, ledger, prefs)
        compose.setContent { NotiflyTheme { PlannerScreen(model, PlannerTab.TODOS, animated = false) } }
        compose.waitUntil(5_000) { model.state.value.loaded }
        val route = nextRoute(model)
        compose.onNodeWithText("Show ended (1)").performClick()
        compose.onNodeWithText("[TEST] Last month's bill").performClick()
        assertEquals("todo-edit/$id", runBlocking { withTimeout(5_000) { route.await() } })
    }
}
