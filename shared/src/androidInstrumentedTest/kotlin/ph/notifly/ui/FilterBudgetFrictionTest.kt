package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import android.accessibilityservice.AccessibilityService
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.TransactionType
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class FilterBudgetFrictionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowDateTimeFieldsStackAndKeepBothControlsReachable() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme {
                    Box(Modifier.width(300.dp)) { DateTimeFields("2026-10-21", "09:30", {}, {}) }
                }
            }
        }

        val date = compose.onNodeWithContentDescription("Choose date")
        val time = compose.onNodeWithContentDescription("Choose time")
        date.assertIsDisplayed().assertHasClickAction()
        time.assertIsDisplayed().assertHasClickAction()
        assertTrue(time.fetchSemanticsNode().boundsInRoot.top > date.fetchSemanticsNode().boundsInRoot.top)
    }

    @Test fun narrowFilterBarKeepsAllThreeEntryPointsVisibleAndSecondaryFiltersReachable() {
        var filters by mutableStateOf(TransactionFilters())
        compose.setContent {
            NotiflyTheme {
                Box(Modifier.width(300.dp)) {
                    TransactionFiltersBar(TransactionsState(filters = filters), emptyMap(), { filters = it }, Modifier.fillMaxWidth())
                }
            }
        }

        compose.onNodeWithText("All").assertIsDisplayed()
        compose.onNodeWithText("Needs review").assertIsDisplayed()
        compose.onNodeWithContentDescription("Filters").assertIsDisplayed().performClick()
        listOf("Income", "Expense", "Transfer", "Hide interest & cashback", "Date", "Account", "Category", "App")
            .forEach { label ->
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
                compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
            }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Income"))
        compose.onNodeWithText("Income").performClick()
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        compose.onNodeWithContentDescription("Filters, 1 active").assertIsDisplayed()
        compose.runOnIdle { assertEquals(setOf(TransactionType.INCOME), filters.types) }
    }

    @Test fun blankExpandedSearchShowsTypeFilteredRowsInsteadOfRecentSearches() {
        val transactions = DemoTransactions()
        val model = TransactionsModel(transactions, DemoLedger(transactions), computeDispatcher = Dispatchers.Main)
        try {
            compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
            compose.waitUntil { model.readState.value.loaded }
            compose.onNodeWithText("Search transactions").performClick()
            compose.onNodeWithText("Recent searches").assertExists()
            compose.onNodeWithContentDescription("Filters").performClick()
            compose.onNodeWithText("Income").performClick()
            compose.waitUntil { model.state.value.filters.types == setOf(TransactionType.INCOME) }
            InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            compose.onNodeWithText("Recent searches").assertDoesNotExist()
            compose.onNodeWithText("No recent searches").assertDoesNotExist()
            compose.runOnIdle { assertEquals(setOf(TransactionType.INCOME), model.state.value.rows.map { it.type }.toSet()) }
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun unusedBudgetIncomeAndSharedGroupControlsStartCollapsed() {
        val model = BudgetsModel(DemoLedger(DemoTransactions()))
        compose.setContent { NotiflyTheme { BudgetsScreen(model) } }
        compose.waitUntil { model.state.value != null }

        compose.onNodeWithText("Planned monthly income").assertDoesNotExist()
        compose.onNodeWithText("Add group").assertDoesNotExist()
        compose.onNodeWithText("Set up").performClick()
        compose.onNodeWithText("Planned monthly income").assertIsDisplayed()
        compose.onNodeWithText("Add group").assertIsDisplayed()
    }
}
