package ph.notifly.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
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

/** Discard prompts for unsaved side-pane and editor drafts, on a forced two-pane window with synthetic data. */
@RunWith(AndroidJUnit4::class)
class UnsavedLeavePromptTest {
    @get:Rule val compose = createAndroidComposeRule<FoldableTestActivity>()
    @After fun clearContent() { FoldableTestActivity.content = {} }

    private var route by mutableStateOf<String?>(null)
    private val bills = DemoBills()
    private val debts = DemoDebts()
    private val transactions = DemoTransactions(listOf(row(1, FIRST), row(2, SECOND)), bills, debts)
    private val titleField = hasSetTextAction() and hasText("Description", substring = true)

    @Test fun tabTapOverDirtyTransactionPaneAsksFirst() {
        launch()
        editRow(FIRST)
        compose.onNode(titleField).performTextReplacement(EDITED)

        tab("Bills")
        assertPrompt("Your edits to this transaction will be lost.")
        compose.onNode(titleField).assertTextContains(EDITED)
        compose.onNodeWithText("Keep editing").performClick()
        assertNoPrompt()
        compose.onNodeWithText("Select a bill").assertDoesNotExist()
        compose.onNode(titleField).assertTextContains(EDITED)

        tab("Bills")
        compose.onNodeWithText("Discard").performClick()
        waitForText("Select a bill")
        tab("Transactions")
        waitForText("Select a transaction")
        compose.onNode(titleField).assertDoesNotExist()
        assertNoPrompt()
        assertEquals(FIRST, storedTitle(1))
    }

    @Test fun discardingACoveredPaneForgetsItsEdits() {
        launch()
        editRow(FIRST)
        compose.onNode(titleField).performTextReplacement(EDITED)
        // The shortcuts stack over the pane and then over the new form, so this list survives the discard.
        route = "edit/0"
        waitForText("Add transaction")
        route = "bills"
        waitForText("Select a bill")
        route = "transactions?filter=review"
        assertPrompt("Your edits to this transaction will be lost.")
        compose.onNodeWithText("Discard").performClick()
        waitForText("Select a transaction")

        back()
        waitForText("Add transaction")
        back()
        waitForText("Select a transaction")
        openRow(FIRST)
        clickWhenEnabled("Edit transaction")
        compose.waitUntil(5_000) { compose.onAllNodes(titleField).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(titleField).assertTextContains(FIRST)
    }

    @Test fun otherRowOverDirtyTransactionPaneAsksFirst() {
        launch()
        editRow(FIRST)
        compose.onNode(titleField).performTextReplacement(EDITED)

        openRow(SECOND)
        assertPrompt("Your edits to this transaction will be lost.")
        compose.onNode(titleField).assertTextContains(EDITED)
        compose.onNodeWithText("Discard").performClick()
        clickWhenEnabled("Edit transaction")
        compose.waitUntil(5_000) { compose.onAllNodes(titleField and hasText(SECOND)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(FIRST, storedTitle(1))
    }

    @Test fun cleanTransactionPaneLeavesWithoutAsking() {
        launch()
        editRow(FIRST)

        tab("Bills")
        waitForText("Select a bill")
        assertNoPrompt()
    }

    @Test fun savedTransactionPaneLeavesWithoutAsking() {
        launch()
        editRow(FIRST)
        compose.onNode(titleField).performTextReplacement(EDITED)
        clickWhenEnabled("Save transaction")
        waitForText("Select a transaction")
        assertNoPrompt()
        assertEquals(EDITED, storedTitle(1))

        tab("Bills")
        waitForText("Select a bill")
        assertNoPrompt()
    }

    @Test fun savingInThePaneDropsUndoForAnEarlierAction() {
        launch()
        tab("Transactions")
        waitForText("Select a transaction")
        openRow(SECOND)
        waitForText("Delete transaction")
        compose.onNodeWithText("Delete transaction").performScrollTo().performClick()
        waitForText("Undo")
        editRow(FIRST)
        // Opening a row changes nothing, so the delete can still be undone.
        compose.onAllNodesWithText("Undo").onFirst().assertIsDisplayed()
        compose.onNode(titleField).performTextReplacement(EDITED)
        clickWhenEnabled("Save transaction")
        waitForText("Select a transaction")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Undo").fetchSemanticsNodes().isEmpty() }
        assertEquals(EDITED, storedTitle(1))
    }

    @Test fun tabTapOverDirtyBillPaneAsksFirst() {
        launch()
        tab("Bills")
        waitForText("Select a bill")
        // The comma keeps the row's "Mark Meralco paid" button out of the match.
        val bill = hasContentDescription("Meralco,", substring = true) and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(bill)
        compose.onAllNodes(bill).onFirst().performClick()
        val name = hasSetTextAction() and hasText("Name")
        compose.waitUntil(5_000) { compose.onAllNodes(name and hasText("Meralco")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(name).performTextReplacement(EDITED)

        tab("Transactions")
        assertPrompt("Your unsaved edits will be lost.")
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNode(name).assertTextContains(EDITED)
        tab("Transactions")
        compose.onNodeWithText("Discard").performClick()
        waitForText("Select a transaction")
    }

    @Test fun tabTapOverDirtyBudgetsAsksFirst() {
        launch(route = "budgets")
        val cap = hasSetTextAction() and hasText("Monthly budget")
        compose.waitUntil(5_000) { compose.onAllNodes(cap).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(cap).performTextReplacement("123")

        tab("Transactions")
        assertPrompt("Your unsaved edits will be lost.")
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNode(cap).assertTextContains("123", substring = true)
        tab("Transactions")
        compose.onNodeWithText("Discard").performClick()
        waitForText("Select a transaction")
    }

    private fun row(id: Long, title: String) = Transaction(id, title, 10_000, type = TransactionType.EXPENSE,
        status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(),
        sourceApp = null, captureId = null, accountId = 1)

    private fun storedTitle(id: Long) = runBlocking { transactions.byId(id)!!.title }

    private fun waitForText(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** These buttons are composed disabled until the editor has loaded, and a click then does nothing. */
    private fun clickWhenEnabled(label: String) {
        val button = hasText(label) and hasClickAction() and isEnabled()
        compose.waitUntil(5_000) { compose.onAllNodes(button).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(button).onFirst().performClick()
    }

    /** Rail items are selectable; screen titles with the same words are not. */
    private fun tab(label: String) {
        val item = hasText(label) and isSelectable()
        compose.waitUntil(5_000) { compose.onAllNodes(item).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(item).performClick()
    }

    private fun openRow(title: String) {
        val row = hasContentDescription(title, substring = true) and hasClickAction()
        compose.waitUntil(5_000) { compose.onAllNodes(row).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(row).onFirst().performClick()
    }

    /** A confirmed row opens read-only, so the form needs one more tap. */
    private fun editRow(title: String) {
        tab("Transactions")
        waitForText("Select a transaction")
        openRow(title)
        clickWhenEnabled("Edit transaction")
        compose.waitUntil(5_000) { compose.onAllNodes(titleField and hasText(title)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertPrompt(text: String) {
        waitForText("Discard changes?")
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    private fun assertNoPrompt() = compose.onNodeWithText("Discard changes?").assertDoesNotExist()

    private fun back() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    private fun launch(route: String? = null) {
        this.route = route
        val preferences = AppPreferences.inMemory()
        runBlocking { preferences.completeOnboarding() }
        val dependencies = module {
            single { preferences }
            single<TransactionRepository> { transactions }
            single<AllowListRepository> { DemoAllowList() }
            single<LedgerRepository> { DemoLedger(transactions, bills) }
            single<GoalRepository> { DemoGoals() }
            single<CardStatementRepository> { DemoCardStatements() }
            single<SpendableRepository> { DemoSpendable() }
            single<PlannerRepository> { DemoPlanner() }
            single<CaptureRepository> { DemoCaptures() }
            single<BillRepository> { bills }
            single<DebtRepository> { debts }
            single<AppCatalogRepository> { ph.notifly.data.catalog.StaticAppCatalog() }
            single<MerchantRuleRepository> { DemoMerchantRules() }
            single<NotificationTemplateRepository> { DemoNotificationTemplates() }
        }
        val fixture = koinApplication { modules(dependencies) }
        FoldableTestActivity.content = {
            DisposableEffect(fixture) { onDispose { fixture.close() } }
            KoinIsolatedContext(fixture) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1200.dp, 800.dp))) {
                    NotiflyApp(launchRoute = this@UnsavedLeavePromptTest.route, animationsEnabled = false)
                }
            }
        }
    }

    private companion object {
        const val FIRST = "[TEST] First row"
        const val SECOND = "[TEST] Second row"
        const val EDITED = "[TEST] Unsaved title"
    }
}
