package ph.notifly.ui

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.navArgument
import androidx.savedstate.read
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
class AppNavigationTest {
    private fun navigation(wide: Boolean = false): AppNavigation {
        val controller = NavHostController(ApplicationProvider.getApplicationContext())
        controller.setViewModelStore(ViewModelStore())
        controller.navigatorProvider.addNavigator(ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = "home") {
            listOf("home", "bills", "bill-review", "debts", "goals", "settings", "accounts", "categories", "budgets", "setup-guide").forEach { route -> composable(route) {} }
            composable("onboarding/{page}") {}
            composable("transactions?filter={filter}", arguments = listOf(navArgument("filter") { nullable = true; defaultValue = null })) {}
            listOf("todo/{id}", "edit/{id}", "bill/{id}", "debt/{id}", "debt-edit/{id}", "pay-debt/{id}", "goal/{id}", "goal-edit/{id}", "account/{id}").forEach { route ->
                composable(route, arguments = listOf(navArgument("id") { type = NavType.LongType })) {}
            }
            composable("planner?tab={tab}", arguments = listOf(navArgument("tab") { nullable = true; defaultValue = null })) {}
            composable("todo-edit/{id}?period={period}", arguments = listOf(navArgument("id") { type = NavType.LongType },
                navArgument("period") { nullable = true; defaultValue = null })) {}
            composable("note-edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {}
        }
        return AppNavigation(controller, wide, mutableStateOf(null), mutableStateOf(null), mutableStateOf(null), mutableStateOf(null))
    }
    private val AppNavigation.route get() = controller.currentDestination?.route?.substringBefore('?')

    @Test fun correctionGuardDefersBothTabAndEditorNavigationUntilDiscardIsAccepted() {
        for (target in listOf("bills", "edit/7")) {
            val nav = navigation()
            var pending: (() -> Unit)? = null
            nav.beforeNavigate = { pending = it; true }
            if (target == "bills") nav.navigate(target) else nav.open(target)
            assertEquals("home", nav.route)
            assertNotNull(pending)
            nav.beforeNavigate = null
            pending!!.invoke()
            assertEquals(target.substringBefore('/'), nav.route?.substringBefore('/'))
        }
    }

    @Test fun completedBillReviewReturnsToTheSameQueueEntry() {
        for (wide in listOf(false, true)) {
            val nav = navigation(wide)
            nav.open("bill-review")
            val queue = nav.controller.currentBackStackEntry
            nav.open("bill/7")
            nav.open("bills")
            assertSame(queue, nav.controller.currentBackStackEntry)
        }
    }

    @Test fun billsTabFromReviewedBillOpensBillsOnTheFirstTap() {
        for (wide in listOf(false, true)) {
            val nav = navigation(wide)
            nav.open("bill-review")
            nav.open("bill/7")
            nav.navigate("bills")
            assertEquals("bills", nav.route)
            assertNull(nav.controller.previousBackStackEntry)
        }
    }

    @Test fun deletingTodoSkipsDetailAndPreservesItsOriginalList() {
        for (origin in listOf("home", "planner")) {
            val nav = navigation()
            nav.navigate(origin)
            val entry = nav.controller.currentBackStackEntry
            nav.open("todo/7")
            nav.open("todo-edit/7")
            nav.open("todo-deleted")
            assertSame(entry, nav.controller.currentBackStackEntry)
            assertEquals(origin, nav.route)
        }
    }

    @Test fun savingTodoStillReturnsToItsDetail() {
        val nav = navigation()
        nav.open("todo/7")
        val detail = nav.controller.currentBackStackEntry
        nav.open("todo-edit/7")
        nav.open("planner")
        assertSame(detail, nav.controller.currentBackStackEntry)
    }

    @Test fun adaptiveSelectionsUsePanesAndReturnToTheirLists() {
        val nav = navigation(wide = true)
        nav.navigate("transactions?filter=review")
        nav.open("edit/7")
        assertEquals("transactions", nav.route)
        assertEquals(7L, nav.transactionPane.value)
        nav.open("transactions")
        assertNull(nav.transactionPane.value)
        nav.navigate("bills"); nav.open("bill/0?due=2027-02-03")
        assertEquals("bill/0?due=2027-02-03", nav.billPane.value)
        assertTrue(nav.canClosePane)
        nav.closePane()
        assertNull(nav.billPane.value)
        nav.navigate("debts"); nav.open("debt/4")
        assertEquals(4L, nav.debtPane.value)
        nav.open("debts")
        assertNull(nav.debtPane.value)
        nav.navigate("settings"); nav.open("budgets")
        assertEquals("settings", nav.route)
        assertEquals("budgets", nav.settingsPane.value)
        nav.closePane()
        assertNull(nav.settingsPane.value)
    }

    @Test fun plannerEditorsReturnToWhereTheyWereOpened() {
        val nav = navigation()
        val home = nav.controller.currentBackStackEntry
        nav.open("todo-edit/0?period=WEEKLY")
        assertEquals("todo-edit/{id}", nav.route)
        nav.open("planner")
        assertSame(home, nav.controller.currentBackStackEntry)
        nav.open("planner")
        val planner = nav.controller.currentBackStackEntry
        assertEquals("planner", nav.route)
        nav.open("note-edit/3")
        nav.open("planner?tab=notes")
        assertSame(planner, nav.controller.currentBackStackEntry)
    }

    @Test fun compactEditorsNavigateAndTopLevelDestinationsClearEarlierScreens() {
        val nav = navigation()
        nav.navigate("transactions")
        nav.open("edit/7")
        assertEquals("edit/{id}", nav.route)
        nav.navigate("bills")
        assertEquals("bills", nav.route)
        assertNull(nav.controller.previousBackStackEntry)
    }

    @Test fun savingAnEditorReturnsToTheSameFilteredTransactionsEntry() {
        val nav = navigation()
        nav.navigate("transactions?filter=review")
        val list = nav.controller.currentBackStackEntry
        nav.open("edit/7")
        nav.navigate("transactions")
        assertEquals("transactions", nav.route)
        assertSame(list, nav.controller.currentBackStackEntry)
    }

    @Test fun savingAnEditedTransactionReturnsToWhereItWasOpened() {
        val nav = navigation()
        nav.navigate("home")
        nav.open("edit/7")
        nav.navigate("transactions")
        assertEquals("home", nav.route)
    }

    @Test fun editorOpeningAnotherTransactionReplacesItselfWithAFreshEntry() {
        val nav = navigation()
        nav.navigate("transactions")
        nav.open("edit/7")
        val source = nav.controller.currentBackStackEntry!!
        val sourceStore = source.viewModelStore
        nav.open("edit/9")
        val child = nav.controller.currentBackStackEntry!!
        assertNotEquals(source.id, child.id)
        assertNotSame(sourceStore, child.viewModelStore)
        assertEquals(9L, child.arguments?.read { getLong("id") })
        nav.controller.popBackStack()
        assertEquals("transactions", nav.route)
    }

    @Test fun addShortcutKeepsAnUnsavedNewEntry() {
        val nav = navigation()
        nav.launch("edit/0")
        val form = nav.controller.currentBackStackEntry
        nav.launch("edit/0")
        assertSame(form, nav.controller.currentBackStackEntry)
        nav.navigate("transactions")
        assertEquals("transactions", nav.route)
    }

    @Test fun addShortcutStacksOverAnUnsavedFormAndSavingReturnsToIt() {
        for (open in listOf("edit/7", "bill/0", "account/4")) {
            val nav = navigation()
            nav.navigate("transactions")
            nav.navigate(open)
            val form = nav.controller.currentBackStackEntry
            val store = form!!.viewModelStore
            nav.launch("edit/0")
            assertEquals(0L, nav.controller.currentBackStackEntry?.arguments?.read { getLong("id") })
            assertSame(form, nav.controller.previousBackStackEntry)
            nav.open("transactions")
            assertSame(form, nav.controller.currentBackStackEntry)
            assertSame(store, nav.controller.currentBackStackEntry?.viewModelStore)
        }
    }

    @Test fun reviewShortcutStacksOverAnUnsavedFormHoweverOftenItIsUsed() {
        val nav = navigation()
        nav.navigate("edit/7")
        val form = nav.controller.currentBackStackEntry
        repeat(2) {
            nav.launch("transactions?filter=review")
            assertEquals("transactions", nav.route)
            assertSame(form, nav.controller.previousBackStackEntry)
        }
    }

    @Test fun addShortcutReturnsToAnUnsavedNewEntryUnderReview() {
        val nav = navigation()
        nav.launch("edit/0")
        val form = nav.controller.currentBackStackEntry
        nav.launch("transactions?filter=review")
        nav.launch("edit/0")
        assertSame(form, nav.controller.currentBackStackEntry)
    }

    @Test fun reviewShortcutOpensAFreshListOverAFormAndAsksBeforeLeavingACorrection() {
        val nav = navigation()
        nav.navigate("account/4")
        val form = nav.controller.currentBackStackEntry
        nav.navigate("transactions?filter=review:4")
        val list = nav.controller.currentBackStackEntry!!
        var pending: (() -> Unit)? = null
        nav.beforeNavigate = { action -> pending = action; true }
        nav.launch("transactions?filter=review")
        assertSame(list, nav.controller.currentBackStackEntry)
        nav.beforeNavigate = null
        pending!!()
        assertTrue(list.id != nav.controller.currentBackStackEntry?.id)
        assertEquals("review", nav.controller.currentBackStackEntry?.arguments?.read { getString("filter") })
        assertSame(form, nav.controller.previousBackStackEntry)
    }

    @Test fun alternatingShortcutsNeverDropTheFormUnderneath() {
        val nav = navigation()
        nav.navigate("edit/7")
        val form = nav.controller.currentBackStackEntry
        for (target in listOf("transactions?filter=review", "bills", "transactions?filter=review")) {
            nav.launch(target)
            assertSame(form, nav.controller.previousBackStackEntry)
        }
    }

    @Test fun shortcutsStackOverBudgetDrafts() {
        val nav = navigation()
        nav.navigate("budgets")
        val form = nav.controller.currentBackStackEntry
        nav.launch("transactions?filter=review")
        assertSame(form, nav.controller.previousBackStackEntry)
        nav.launch("edit/0")
        nav.open("transactions")
        assertSame(form, nav.controller.currentBackStackEntry)
    }

    @Test fun addShortcutKeepsAPaneEditOnAListStackedOverAForm() {
        val nav = navigation(wide = true)
        nav.navigate("edit/7")
        nav.launch("transactions?filter=review")
        val list = nav.controller.currentBackStackEntry
        nav.open("edit/3")
        nav.launch("edit/0")
        assertSame(list, nav.controller.previousBackStackEntry)
        assertEquals(3L, nav.transactionPane.value)
    }

    @Test fun shortcutsStackOverAnOpenBillOrSettingsPane() {
        for ((list, pane) in listOf("bills" to "bill/4", "settings" to "budgets")) {
            val nav = navigation(wide = true)
            nav.navigate(list)
            nav.open(pane)
            val owner = nav.controller.currentBackStackEntry
            repeat(2) {
                nav.launch("transactions?filter=review")
                assertEquals("transactions", nav.route)
                assertSame(owner, nav.controller.previousBackStackEntry)
            }
            nav.controller.popBackStack()
            nav.launch("edit/0")
            nav.open("transactions")
            assertSame(owner, nav.controller.currentBackStackEntry)
            assertEquals(pane, if (list == "bills") nav.billPane.value else nav.settingsPane.value)
        }
    }

    @Test fun shortcutsFromListsAndDetailsNavigateNormally() {
        for (from in listOf("home", "goals", "goal/4", "transactions")) {
            val nav = navigation()
            nav.navigate(from)
            nav.launch("transactions?filter=review")
            assertEquals("transactions", nav.route)
            assertNull(nav.controller.previousBackStackEntry)
        }
    }

    @Test fun addShortcutLeavesAnOpenTransactionPaneAlone() {
        val nav = navigation(wide = true)
        nav.navigate("transactions")
        val list = nav.controller.currentBackStackEntry
        nav.open("edit/0")
        nav.launch("edit/0")
        assertSame(list, nav.controller.currentBackStackEntry)
        nav.open("edit/7")
        nav.launch("edit/0")
        assertEquals("edit/{id}", nav.route)
        nav.open("transactions")
        assertSame(list, nav.controller.currentBackStackEntry)
        assertEquals(7L, nav.transactionPane.value)
    }

    @Test fun archiveChecklistReviewOpensOverTheAccountEditor() {
        val nav = navigation()
        nav.navigate("accounts")
        nav.navigate("account/7")
        val editor = nav.controller.currentBackStackEntry
        nav.navigate("transactions?filter=review:7")
        assertEquals("transactions", nav.route)
        assertSame(editor, nav.controller.previousBackStackEntry)
        assertTrue(nav.controller.popBackStack())
        assertSame(editor, nav.controller.currentBackStackEntry)
    }

    @Test fun accountSaveReturnsToSettingsOrItsOriginalScreen() {
        val nav = navigation()
        nav.navigate("settings"); nav.navigate("account/4"); nav.navigate("accounts")
        assertEquals("settings", nav.route)
        nav.navigate("home"); nav.navigate("account/4"); nav.navigate("accounts")
        assertEquals("home", nav.route)
        nav.navigate("accounts"); nav.navigate("account/4"); nav.navigate("accounts")
        assertEquals("accounts", nav.route)
    }

    @Test fun setupGuideOpenedFromSettingsOpensAccounts() {
        val nav = navigation()
        nav.navigate("settings"); nav.navigate("setup-guide"); nav.navigate("accounts")
        assertEquals("accounts", nav.route)
    }

    @Test fun manualOnboardingStartsAccountSetupAndNeverReturnsToCaptureSetup() {
        val nav = navigation()
        nav.navigate("onboarding/1")
        nav.open("account/0")
        assertEquals("account/{id}", nav.route)
        assertEquals("home", nav.controller.previousBackStackEntry?.destination?.route)
        nav.navigate("accounts")
        assertEquals("home", nav.route)
        assertNull(nav.controller.previousBackStackEntry)
    }

    @Test fun savedGoalReplacesItsEditorAndOldDetail() {
        val nav = navigation()
        nav.navigate("goals"); nav.navigate("goal/4"); nav.navigate("goal-edit/4")
        nav.open("goal/4")
        assertEquals("goal/{id}", nav.route)
        nav.controller.popBackStack()
        assertEquals("goals", nav.route)
        nav.navigate("goal-edit/0"); nav.open("goal/9")
        nav.controller.popBackStack()
        assertEquals("goals", nav.route)
    }

    @Test fun savedDebtReplacesItsEditorAndOldDetail() {
        val nav = navigation()
        nav.navigate("debts"); nav.navigate("debt/4"); nav.navigate("debt-edit/4")
        nav.open("debt/4")
        assertEquals("debt/{id}", nav.route)
        nav.controller.popBackStack()
        assertEquals("debts", nav.route)
    }

    @Test fun deletingGoalReturnsToExistingListOrReplacesDirectDetail() {
        val fromList = navigation()
        fromList.navigate("goals"); fromList.navigate("goal/4"); fromList.navigate("goals")
        assertEquals("goals", fromList.route)
        fromList.controller.popBackStack()
        assertEquals("home", fromList.route)

        val direct = navigation()
        direct.navigate("goal/4"); direct.navigate("goals")
        assertEquals("goals", direct.route)
        direct.controller.popBackStack()
        assertEquals("home", direct.route)
    }

}
