package ph.notifly.ui

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class BudgetsControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun repeatedSaveScrollsToAndFocusesAnOffscreenInvalidCategory() {
        val ledger = DemoLedger(DemoTransactions())
        val ids = runBlocking {
            (1..12).map { ledger.saveCategory(Category(name = "Budget category $it", type = TransactionType.EXPENSE)) }
        }
        val model = BudgetsModel(ledger)
        model.categoryDrafts[ids.last()] = "invalid"
        lateinit var focusManager: FocusManager
        compose.setContent {
            focusManager = LocalFocusManager.current
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme { Surface(Modifier.fillMaxSize()) { BudgetsScreen(model) } }
            }
        }
        compose.waitUntil { model.state.value != null }
        compose.onNodeWithText("Save budgets").performClick()
        compose.onNodeWithText("Budget category 12").assertIsDisplayed().assertIsFocused()
        compose.runOnIdle { focusManager.clearFocus(force = true) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("Save budgets").performClick()
        compose.onNodeWithText("Budget category 12").assertIsDisplayed().assertIsFocused()
    }

    @Test fun groupingACategoryDiscardsItsHiddenInvalidBudgetOnSave() {
        val ledger = DemoLedger(DemoTransactions())
        val category = runBlocking { ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE } }
        val model = BudgetsModel(ledger)
        model.loadGroups(emptyList())
        model.categoryDrafts[category.id] = "invalid"
        model.addGroup()
        model.updateGroup(model.groupDrafts!!.single().copy(name = "Shared", amount = "20", categoryIds = setOf(category.id)))
        compose.setContent { NotiflyTheme { BudgetsScreen(model) } }
        compose.waitUntil { model.state.value != null }
        compose.onNodeWithText("Save budgets").performClick()
        compose.waitUntil { runBlocking { ledger.observeBudgetGroups().first().isNotEmpty() } }
        assertEquals(setOf(category.id), runBlocking { ledger.observeBudgetGroups().first().single().categoryIds })
        assertNull(runBlocking { ledger.observeCategories().first().first { it.id == category.id }.budgetMinor })
    }

    @Test fun duplicateMembershipIsFocusedAndBlockedBeforeRepositorySave() {
        val ledger = DemoLedger(DemoTransactions())
        val category = runBlocking { ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE } }
        var saves = 0
        val repository = object : LedgerRepository by ledger {
            override suspend fun saveBudgetPlan(config: FinancialConfiguration, budgets: Map<Long, Long?>, groups: List<BudgetGroup>,
                                                rollovers: Map<Long, Rollover>) {
                saves++
                ledger.saveBudgetPlan(config, budgets, groups, rollovers)
            }
        }
        val model = BudgetsModel(repository)
        model.loadGroups(emptyList())
        repeat(2) {
            model.addGroup()
            model.updateGroup(model.groupDrafts!!.last().copy(name = "Group $it", amount = "20", categoryIds = setOf(category.id)))
        }
        compose.setContent { NotiflyTheme { BudgetsScreen(model) } }
        compose.waitUntil { model.state.value != null }
        compose.onAllNodesWithText("Fixed monthly limit").onFirst().performScrollTo().performTextReplacement("25")
        compose.onNodeWithText("Save budgets").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasText(category.name) and hasClickAction() and isFocused()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText("Each category can belong to one group.").onFirst().assertIsDisplayed()
        compose.onAllNodes(hasText(category.name) and hasClickAction()).onFirst().assertIsFocused()
        compose.runOnIdle { assertEquals(0, saves) }
    }

    @Test fun groupValidationFocusesNameAmountAndRequiredIncome() {
        val model = BudgetsModel(DemoLedger(DemoTransactions()))
        model.loadGroups(emptyList())
        model.addGroup()
        compose.setContent { NotiflyTheme { BudgetsScreen(model) } }
        compose.waitUntil { model.state.value != null }
        compose.onNodeWithText("Save budgets").performClick()
        compose.onNodeWithText("Group name").assertIsFocused().performTextReplacement("Shared")
        compose.onNodeWithText("Save budgets").performClick()
        compose.onNodeWithText("Fixed monthly limit").assertIsFocused()
        compose.onNodeWithText("Use percent of planned income").performScrollTo().performClick()
        compose.onNodeWithText("Save budgets").performClick()
        compose.onNodeWithText("Planned monthly income").assertIsFocused().performTextReplacement("100")
        compose.onNodeWithText("Save budgets").performClick()
        compose.onNodeWithText("Percent of planned income").assertIsFocused().assertIsDisplayed().performTextReplacement("10")
        compose.runOnIdle { model.monthlyDraft = "1" }
        compose.onNodeWithText("Save budgets").performClick()
        compose.onNodeWithText("Monthly budget").assertIsFocused().assertIsDisplayed()
    }

    @Test fun percentagePreviewAndSharedCategoryNameFollowEditsAndSave() {
        val ledger = DemoLedger(DemoTransactions())
        val category = runBlocking { ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE } }
        val model = BudgetsModel(ledger)
        model.loadGroups(emptyList())
        model.plannedIncomeDraft = "1000.01"
        model.addGroup()
        // As in the app; otherwise the keyboard pushes the whole window up and the row off screen.
        @Suppress("DEPRECATION")
        compose.runOnUiThread { compose.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
        model.updateGroup(model.groupDrafts!!.single().copy(name = "Essentials", amount = "12.34", percent = true, categoryIds = setOf(category.id)))
        compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) { BudgetsScreen(model) } } }
        compose.waitUntil { model.state.value != null }
        compose.onNodeWithText("Monthly limit · ₱123.40").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Percent of planned income").performTextReplacement("10")
        compose.onNodeWithText("Monthly limit · ₱100.00").performScrollTo().assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Shares Essentials limit"))
        compose.onNodeWithText("Shares Essentials limit").assertIsDisplayed()
        compose.onNodeWithText("Save budgets").performClick()
        compose.waitUntil { runBlocking { ledger.observeBudgetGroups().first().isNotEmpty() } }
        assertEquals(10_000L, runBlocking { ledger.observeBudgetGroups().first().single().limit(100_001) })
        assertNull(runBlocking { ledger.observeCategories().first().first { it.id == category.id }.budgetMinor })
    }
}
