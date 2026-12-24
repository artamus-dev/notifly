package ph.notifly.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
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

/** The Home carousel: to-dos before Goals, then Notes, with accessible next/previous actions. */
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

    private fun start(goals: List<GoalStatus>, goalsModel: GoalsModel? = null, fontScale: Float = 1f): HomeModel {
        runBlocking { prefs.setHideAmounts(false) }
        val home = HomeModel(transactions, DemoAllowList(), prefs, ledger)
        val model = PlannerModel(planner, transactions, ledger, prefs)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                NotiflyTheme { HomeScreen(home, goals = goals, planner = model, goalsModel = goalsModel) }
            }
        }
        compose.waitUntil(5_000) { model.state.value.loaded && home.state.value.loaded }
        showCarousel()
        return home
    }

    private fun clearPlanner() = runBlocking {
        listOf(1L, 2L, 3L, 4L, 5L).forEach { planner.deleteTodo(it) }; listOf(1L, 2L).forEach { planner.deleteNote(it) }
    }

    private fun carouselActions() = carousel().fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    private val isCarousel = SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription) and
        SemanticsMatcher("is the carousel") { node -> node.config.getOrNull(SemanticsProperties.StateDescription)?.contains(" of ") == true }

    private fun carousel() = compose.onNode(isCarousel)

    // The carousel sits at the foot of Home, so the lazy grid has to reach it before it is composed.
    private fun showCarousel() { compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(isCarousel) }

    private fun runAction(label: String) {
        compose.waitUntil(5_000) {
            val action = carousel().fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions)?.firstOrNull { it.label == label }
                ?: return@waitUntil false
            compose.runOnIdle { assertTrue(action.action()) }
            true
        }
        compose.waitForIdle()
    }

    @Test fun todoPeriodsLeadGoalsAndNotesWithFiniteActions() {
        start(listOf(goal), fontScale = 1.5f)
        carousel().performScrollTo()
        listOf("Today", "This week", "This month", "Goals", "Notes").forEachIndexed { index, title ->
            carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "$title, card ${index + 1} of 5"))
            if (index == 0) assertEquals(listOf("Next card"), carouselActions())
            if (index < 4) runAction("Next card")
        }
        assertEquals(listOf("Previous card"), carouselActions())
        runAction("Previous card")
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goals, card 4 of 5"))
    }

    private fun cards(vararg keys: String) = keys.map { key -> HomeCard(key, key) { Text(key) } }

    @Test fun plannerLoadingDoesNotSelectGoalsBeforeTodosArrive() {
        val goals: @androidx.compose.runtime.Composable () -> Unit = { Text("Goals") }
        assertEquals(emptyList<String>(), homeCards(goals, PlannerState(), null, false) {}.map { it.key })
        assertEquals(listOf("goals"), homeCards(goals, null, null, false) {}.map { it.key })
        assertEquals(listOf("planner-start"), homeCards(null, PlannerState(loaded = true), null, false) {}.map { it.key })
    }

    @Test fun selectedCardSurvivesInsertionAndFallsBackWhenRemoved() {
        val state = mutableStateOf(cards("Today", "Goals", "Notes"))
        compose.setContent { NotiflyTheme { HomeCarousel(state.value) } }
        runAction("Next card")
        compose.runOnIdle { state.value = cards("Today", "This week", "Goals", "Notes") }
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goals, card 3 of 4"))
        runAction("Next card")
        compose.runOnIdle { state.value = cards("Today", "Goals") }
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goals, card 2 of 2"))
        compose.runOnIdle { state.value = cards("Today") }
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Today, card 1 of 1"))
        assertEquals(emptyList<String>(), carouselActions())
    }

    @Test fun restoredCardKeepsItsKeyWhenItsIndexChanges() {
        var restoredCards = cards("Today", "Goals", "Notes")
        val restoration = StateRestorationTester(compose)
        restoration.setContent { NotiflyTheme { HomeCarousel(restoredCards) } }
        runAction("Next card")
        // Plain data changes only when the saved composition is recreated, as after data reload on launch.
        restoredCards = cards("Today", "This week", "Goals", "Notes")
        restoration.emulateSavedInstanceStateRestore()
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goals, card 3 of 4"))
    }

    @Test fun restoredGoalsCardSurvivesGoalsArrivingAfterThePlanner() {
        runBlocking { prefs.setHideAmounts(false) }
        val home = HomeModel(transactions, DemoAllowList(), prefs, ledger)
        val model = PlannerModel(planner, transactions, ledger, prefs)
        // Plain data so emptying goals changes only the recreated composition; the tick then delivers them late.
        var goals = listOf(goal)
        val arrived = mutableStateOf(0)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { arrived.value; NotiflyTheme { HomeScreen(home, goals = goals, planner = model) } }
        compose.waitUntil(5_000) { model.state.value.loaded && home.state.value.loaded }
        showCarousel()
        repeat(3) { runAction("Next card") }
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goals, card 4 of 5"))
        // After a configuration change the planner model survives loaded, but the app's goals flow restarts empty.
        goals = emptyList()
        restoration.emulateSavedInstanceStateRestore()
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Notes, card 4 of 4"))
        compose.runOnIdle { goals = listOf(goal); arrived.value++ }
        carousel().performScrollTo()
        assertEquals("Goals, card 4 of 5", carousel().fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test fun emptyCarouselCanGainAndLoseItsOnlyCard() {
        val state = mutableStateOf(emptyList<HomeCard>())
        compose.setContent { NotiflyTheme { HomeCarousel(state.value) } }
        carousel().assertDoesNotExist()
        compose.runOnIdle { state.value = cards("Goals") }
        carousel().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Goals, card 1 of 1"))
        assertEquals(emptyList<String>(), carouselActions())
        compose.runOnIdle { state.value = emptyList() }
        carousel().assertDoesNotExist()
    }

    @Test fun everyCardIsAsTallAsTheTallestWithItsFooterAtTheBottom() {
        start(listOf(goal))
        carousel().performScrollTo()
        // Today holds one to-do and This month three, yet their Add to-do footers sit at the same height.
        val nodes = compose.onAllNodesWithText("Add mission")
        assertEquals(3, nodes.fetchSemanticsNodes().size)
        // Offscreen pages have clipped zero bounds; compare their actual layout positions instead.
        val footers = (0..2).map { nodes[it].getUnclippedBoundsInRoot().top }
        assertTrue(footers.first().value > 0f)
        assertEquals("footers at $footers", 1, footers.distinct().size)
    }

    @Test fun theStretchedGoalsCardStillOpensItsQuickMenu() {
        start(listOf(goal), GoalsModel(DemoGoals(), ledger, prefs))
        carousel().performScrollTo()
        repeat(3) { runAction("Next card") }
        compose.onNodeWithText("[TEST] Goal").performClick()
        compose.onNodeWithText("Set aside").assertIsDisplayed()
    }

    @Test fun tickingATodayToDoMarksItDone() {
        start(emptyList())
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Current balance"))
        showCarousel()
        compose.onNode(hasContentDescription("Log cash spending") and isToggleable()).assertIsOff().performClick()
        compose.waitUntil(5_000) { runBlocking { planner.todo(3) }?.doneFor != null }
        compose.onNode(hasContentDescription("Log cash spending") and isToggleable()).assertIsOn()
    }

    @Test fun withNothingPlannedTheStarterCardOffersToAdd() {
        clearPlanner()
        start(emptyList())
        compose.onNodeWithText("Missions and notes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Add mission").assertIsDisplayed()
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

    @Test fun thePlannerOpensAnEndedToDoDetail() {
        val id = leaveOnlyAnEndedToDo()
        runBlocking { prefs.setHideAmounts(false) }
        val model = PlannerModel(planner, transactions, ledger, prefs)
        compose.setContent { NotiflyTheme { PlannerScreen(model, PlannerTab.TODOS, animated = false) } }
        compose.waitUntil(5_000) { model.state.value.loaded }
        val route = nextRoute(model)
        compose.onNodeWithText("Show ended (1)").performClick()
        compose.onNodeWithText("[TEST] Last month's bill").performClick()
        assertEquals("todo/$id", runBlocking { withTimeout(5_000) { route.await() } })
    }
}
