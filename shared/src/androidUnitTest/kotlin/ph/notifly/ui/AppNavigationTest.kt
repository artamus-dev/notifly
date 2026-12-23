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
            listOf("home", "bills", "bill-review", "debts", "goals", "settings", "accounts", "categories", "budgets", "pay-schedule", "setup-guide", "insights/fees").forEach { route -> composable(route) {} }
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

    private fun dirtyPane(wide: Boolean = true) = navigation(wide).apply {
        navigate("transactions")
        transactionPane.value = 7L
        paneDirty.value = true
    }

    @Test fun thePaneEditorsOwnSaveAndSplitNeverAsk() {
        for ((target, pane) in listOf("transactions" to null, "edit/9" to 9L)) {
            val nav = dirtyPane()
            nav.open(target)
            assertNull(nav.held)
            assertEquals(pane, nav.transactionPane.value)
        }
    }

    @Test fun leavingADirtyPaneWaitsForDiscard() {
        for (leave in listOf<AppNavigation.() -> Unit>({ tab("bills") }, { launch("transactions?filter=review") }, { launch("bills") },
            { openFromList("edit/9") }, { openFromList("edit/0") })) {
            val nav = dirtyPane()
            val list = nav.controller.currentBackStackEntry
            nav.leave()
            assertTrue(nav.held!!.pane)
            assertSame(list, nav.controller.currentBackStackEntry)
            assertEquals(7L, nav.transactionPane.value)
            nav.keepEditing()
            assertNull(nav.held)
            nav.leave()
            nav.discardAndLeave()
            assertNull(nav.held)
            assertFalse(nav.paneDirty.value)
            assertNotEquals(7L, nav.transactionPane.value)
        }
    }

    private class FakeEditor(var dirty: Boolean = true) {
        var discarded = false
        val guard = EditorGuard({ dirty }) { discarded = true; dirty = false }
    }

    /** [pane] open and reporting on [list]; a null [list] is the full-screen editor [pane]. */
    private fun editing(list: String?, pane: String, editor: FakeEditor) = navigation(wide = list != null).apply {
        navigate(list ?: pane)
        if (list != null) open(pane)
        editorGuards += editor.guard
    }

    @Test fun leavingADirtyBillBudgetsOrPayScheduleWaitsForDiscard() {
        val cases = listOf<Triple<String?, String, List<AppNavigation.() -> Unit>>>(
            Triple("bills", "bill/4", listOf({ tab("home") }, { openFromList("bill/9") }, { openFromList("bill/0") })),
            Triple("settings", "budgets", listOf({ tab("bills") }, { openFromList("pay-schedule") })),
            Triple("settings", "pay-schedule", listOf({ tab("home") }, { openFromList("budgets") })),
            Triple(null, "budgets", listOf({ tab("home") }, { tab("bills") })),
            Triple(null, "pay-schedule", listOf({ tab("home") }, { tab("bills") })),
        )
        for ((list, pane, leaves) in cases) for (leave in leaves) {
            val editor = FakeEditor()
            val nav = editing(list, pane, editor)
            val entry = nav.controller.currentBackStackEntry
            val selected = nav.billPane.value to nav.settingsPane.value
            nav.leave()
            assertSame(editor.guard, nav.held!!.editor, "$pane")
            assertSame(entry, nav.controller.currentBackStackEntry)
            nav.keepEditing()
            assertFalse(editor.discarded)
            assertEquals(selected, nav.billPane.value to nav.settingsPane.value)
            nav.leave()
            nav.discardAndLeave()
            assertTrue(editor.discarded)
            assertNull(nav.held)
            assertTrue(nav.controller.currentBackStackEntry !== entry || selected != nav.billPane.value to nav.settingsPane.value)
        }
    }

    @Test fun aCleanBillBudgetsOrPayScheduleNeverAsks() {
        for ((list, pane, next) in listOf(Triple("bills", "bill/4", "bill/9"), Triple("settings", "budgets", "pay-schedule"),
            Triple("settings", "pay-schedule", "budgets"), Triple(null, "budgets", null), Triple(null, "pay-schedule", null))) {
            val nav = editing(list, pane, FakeEditor(dirty = false))
            next?.let(nav::openFromList)
            nav.tab("home")
            assertNull(nav.held, pane)
            assertEquals("home", nav.route)
        }
        val launched = editing("bills", "bill/4", FakeEditor(dirty = false))
        launched.launch("transactions?filter=review")
        assertNull(launched.held)
    }

    @Test fun aDirtyEditorsOwnNavigationAndStayingPutNeverAsk() {
        val saved = editing("bills", "bill/4", FakeEditor())
        saved.open("bills")
        assertNull(saved.held)
        assertNull(saved.billPane.value)
        val addDebt = editing("bills", "bill/4", FakeEditor())
        addDebt.open("debt-edit/0")
        assertNull(addDebt.held)
        assertEquals("debt-edit/{id}", addDebt.route)
        val staying = editing("bills", "bill/4", FakeEditor())
        staying.openFromList("bill/4")
        staying.tab("bills")
        assertNull(staying.held)
        assertEquals("bill/4", staying.billPane.value)
    }

    @Test fun launchStacksOverADirtyEditorWithoutAsking() {
        for ((list, pane) in listOf("bills" to "bill/4", "settings" to "budgets", null to "pay-schedule")) {
            val editor = FakeEditor()
            val nav = editing(list, pane, editor)
            val owner = nav.controller.currentBackStackEntry
            nav.launch("transactions?filter=review")
            assertNull(nav.held)
            assertFalse(editor.discarded)
            assertSame(owner, nav.controller.previousBackStackEntry)
        }
    }

    @Test fun undoForAnotherRowKeepsADirtyPane() {
        val other = dirtyPane()
        other.showUndo(9L)
        assertEquals(7L, other.transactionPane.value)

        val same = dirtyPane()
        same.showUndo(7L)
        assertNull(same.transactionPane.value)

        val clean = dirtyPane().apply { paneDirty.value = false }
        clean.showUndo(9L)
        assertNull(clean.transactionPane.value)
    }

    @Test fun tabAndLaunchCompleteAfterDiscard() {
        val tabbed = dirtyPane()
        tabbed.tab("bills"); tabbed.discardAndLeave()
        assertEquals("bills", tabbed.route)
        assertNull(tabbed.transactionPane.value)

        val launched = dirtyPane()
        launched.launch("transactions?filter=review"); launched.discardAndLeave()
        assertEquals("review", launched.controller.currentBackStackEntry?.arguments?.read { getString("filter") })
        assertNull(launched.transactionPane.value)

        val switched = dirtyPane()
        switched.openFromList("edit/9"); switched.discardAndLeave()
        assertEquals(9L, switched.transactionPane.value)
    }

    @Test fun nothingAsksWhenThePaneSurvives() {
        for (stay in listOf<AppNavigation.() -> Unit>({ tab("transactions") }, { openFromList("edit/7") }, { launch("edit/0") },
            { navigate("settings"); tab("transactions") })) {
            val nav = dirtyPane()
            nav.stay()
            assertNull(nav.held)
            assertEquals(7L, nav.transactionPane.value)
        }
    }

    @Test fun aCleanPaneNeverAsks() {
        val nav = dirtyPane()
        nav.paneDirty.value = false
        nav.openFromList("edit/9")
        nav.tab("bills")
        assertNull(nav.held)
        assertEquals("bills", nav.route)
    }

    @Test fun aDirtyPaneUnderAnotherScreenOrAnotherReviewListStillAsks() {
        val covered = dirtyPane()
        covered.navigate("settings")
        covered.tab("bills")
        assertTrue(covered.held!!.pane)

        val stacked = navigation(wide = true)
        stacked.navigate("edit/7")
        stacked.launch("transactions?filter=review")
        stacked.openFromList("edit/3")
        stacked.paneDirty.value = true
        val list = stacked.controller.currentBackStackEntry
        stacked.launch("transactions?filter=review")
        assertTrue(stacked.held!!.pane)
        assertSame(list, stacked.controller.currentBackStackEntry)
    }

    @Test fun tabAsksBeforeDroppingACoveredFormButBackDoesNot() {
        for (between in listOf(null, "settings")) {
            val nav = navigation()
            nav.navigate("account/4")
            val form = nav.controller.currentBackStackEntry
            nav.launch("transactions?filter=review")
            between?.let(nav::navigate)
            nav.tab("bills")
            assertTrue(nav.held!!.form)
            nav.keepEditing()
            if (between != null) nav.controller.popBackStack()
            nav.controller.popBackStack()
            assertNull(nav.held)
            assertSame(form, nav.controller.currentBackStackEntry)
            nav.launch("transactions?filter=review")
            nav.tab("bills")
            nav.discardAndLeave()
            assertEquals("bills", nav.route)
            assertNull(nav.controller.previousBackStackEntry)
        }
    }

    @Test fun aFormUnderAListWithAnOpenPaneStillAsks() {
        val nav = navigation(wide = true)
        nav.navigate("edit/7")
        nav.launch("bills")
        nav.open("bill/4")
        val list = nav.controller.currentBackStackEntry
        nav.tab("home")
        assertTrue(nav.held!!.form)
        assertSame(list, nav.controller.currentBackStackEntry)
    }

    @Test fun aCoveredReadOnlyReportNeverAsks() {
        val nav = navigation(wide = true)
        nav.navigate("insights/fees")
        nav.navigate("budgets")
        nav.tab("bills")
        assertNull(nav.held)
        assertEquals("bills", nav.route)
    }

    @Test fun aCoveredPaneAsksOnlyWhenItCanHoldInput() {
        for ((list, pane, asks) in listOf(Triple("debts", "debt/4", false), Triple("settings", "accounts", false),
            Triple("settings", "budgets", true), Triple("bills", "bill/4", true))) {
            val nav = navigation(wide = true)
            nav.navigate(list)
            nav.open(pane)
            nav.navigate("goals")
            nav.tab("transactions")
            assertEquals(asks, nav.held?.form == true, pane)
            assertEquals(if (asks) "goals" else "transactions", nav.route)
        }
    }

    @Test fun aCoveredQueueOrMissionNeverAsks() {
        for (covered in listOf("bill-review", "todo/3")) {
            val nav = navigation()
            nav.navigate(covered)
            nav.launch("transactions?filter=review")
            nav.tab("debts")
            assertNull(nav.held)
            assertEquals("debts", nav.route)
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
            nav.tab("bills")
            assertNull(nav.held)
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
        nav.tab("bills"); nav.open("bill/0?due=2027-02-03")
        assertEquals("bill/0?due=2027-02-03", nav.billPane.value)
        assertTrue(nav.canClosePane)
        nav.closePane()
        assertNull(nav.billPane.value)
        nav.tab("debts"); nav.open("debt/4")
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
        nav.tab("transactions")
        nav.open("edit/7")
        assertEquals("edit/{id}", nav.route)
        nav.tab("bills")
        assertEquals("bills", nav.route)
        assertNull(nav.controller.previousBackStackEntry)
    }

    @Test fun savingAnEditorReturnsToTheSameFilteredTransactionsEntry() {
        val nav = navigation()
        nav.navigate("transactions?filter=review")
        val list = nav.controller.currentBackStackEntry
        nav.open("edit/7")
        nav.tab("transactions")
        assertEquals("transactions", nav.route)
        assertSame(list, nav.controller.currentBackStackEntry)
    }

    @Test fun savingAnEditedTransactionReturnsToWhereItWasOpened() {
        val nav = navigation()
        nav.tab("home")
        nav.open("edit/7")
        nav.tab("transactions")
        assertEquals("home", nav.route)
    }

    @Test fun editorOpeningAnotherTransactionReplacesItselfWithAFreshEntry() {
        val nav = navigation()
        nav.tab("transactions")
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
        nav.tab("transactions")
        assertEquals("transactions", nav.route)
    }

    @Test fun addShortcutStacksOverAnUnsavedFormAndSavingReturnsToIt() {
        for (open in listOf("edit/7", "bill/0", "account/4")) {
            val nav = navigation()
            nav.tab("transactions")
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
        nav.tab("transactions")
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
        nav.tab("home"); nav.navigate("account/4"); nav.navigate("accounts")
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
        nav.tab("debts"); nav.navigate("debt/4"); nav.navigate("debt-edit/4")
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

    @Test fun aNewEntryReturnsToWhereAddWasOpened() {
        for (from in listOf("home", "transactions", "goals", "goal/4")) {
            val nav = navigation()
            nav.tab("home")
            if (from != "home") nav.navigate(from)
            val origin = nav.controller.currentBackStackEntry
            nav.open("edit/0")
            nav.open("transaction-added")
            assertSame(origin, nav.controller.currentBackStackEntry, from)
        }
    }

    @Test fun aNewEntryReturnsToTheFormItCoveredOrThePaneList() {
        val covered = navigation()
        covered.navigate("account/4")
        val form = covered.controller.currentBackStackEntry
        covered.launch("edit/0")
        covered.open("transaction-added")
        assertSame(form, covered.controller.currentBackStackEntry)

        val pane = navigation(wide = true)
        pane.navigate("transactions")
        pane.openFromList("edit/0")
        assertEquals(0L, pane.transactionPane.value)
        pane.open("transaction-added")
        assertEquals("transactions", pane.route)
        assertNull(pane.transactionPane.value)
    }

    @Test fun aNewEntryFromAShortcutReturnsToTheScreenItWasLaunchedOver() {
        for (from in listOf("home", "goals", "transactions")) {
            val nav = navigation()
            nav.tab("home")
            if (from != "home") nav.navigate(from)
            val origin = nav.controller.currentBackStackEntry
            nav.launch("edit/0")
            nav.open("transaction-added")
            assertSame(origin, nav.controller.currentBackStackEntry, from)
        }
    }

    @Test fun addingSomethingElseReplacesTheEmptyEntry() {
        for (target in listOf("bill/0", "debt-edit/0", "goal-edit/0", "todo-edit/0", "note-edit/0")) {
            val nav = navigation()
            nav.tab("home")
            val origin = nav.controller.currentBackStackEntry
            nav.open("edit/0")
            nav.replaceAdd(target)
            assertEquals(target.substringBefore('/'), nav.route?.substringBefore('/'))
            nav.controller.popBackStack()
            assertSame(origin, nav.controller.currentBackStackEntry, target)
        }
    }

    @Test fun addingSomethingElseKeepsTheFormUnderneathAndClosesTheAddPane() {
        val covered = navigation()
        covered.navigate("bill/4")
        val form = covered.controller.currentBackStackEntry
        covered.launch("edit/0")
        covered.replaceAdd("bill/0")
        assertSame(form, covered.controller.previousBackStackEntry)

        val pane = navigation(wide = true)
        pane.navigate("transactions")
        val list = pane.controller.currentBackStackEntry
        pane.openFromList("edit/0")
        pane.paneDirty.value = true
        pane.replaceAdd("bill/0")
        assertNull(pane.transactionPane.value)
        assertFalse(pane.paneDirty.value)
        assertSame(list, pane.controller.previousBackStackEntry)
    }
}
