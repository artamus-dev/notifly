package ph.notifly.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Clock

@RunWith(AndroidJUnit4::class)
class TransactionSearchSwipeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun accessibleDeleteRequiresConfirmationAndCanBeCancelled() {
        val source = DemoTransactions(listOf(Transaction(
            id = 1, title = "[TEST] Accessible delete", amountMinor = 10000, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Other",
            occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1,
        )))
        val model = TransactionsModel(source, DemoLedger(source))
        compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
        compose.waitUntil { model.state.value.rows.isNotEmpty() }
        val transaction = model.state.value.rows.first()
        val row = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        val delete = row.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Delete transaction" }
        compose.runOnIdle {
            check(delete.action())
        }
        compose.onNodeWithText("Delete transaction?").assertIsDisplayed()
        assertEquals(transaction, runBlocking { source.byId(transaction.id) })
        compose.onNodeWithText("Cancel").performClick()
        row.assertExists()
        compose.runOnIdle {
            check(delete.action())
        }
        compose.onNodeWithText("Delete", substring = false).performClick()
        compose.waitUntil { runBlocking { source.byId(transaction.id) == null } }
    }

    @Test fun recentSearchesCanBeReusedRemovedAndCleared() {
        val source = DemoTransactions()
        val model = TransactionsModel(source, DemoLedger(source))
        compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNodeWithText("Recent searches").assertExists()
        compose.onNodeWithText("No recent searches").assertExists()
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("Coffee")
        compose.onAllNodes(hasSetTextAction()).onLast().performImeAction()
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNodeWithText("Coffee").performClick()
        compose.runOnIdle { assertEquals("Coffee", model.state.value.query) }
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNode(hasSetTextAction()).performClick()
        compose.onNodeWithContentDescription("Remove recent search: Coffee").performClick()
        compose.onNodeWithText("No recent searches").assertExists()
        compose.runOnIdle { model.rememberSearch("Tea"); model.rememberSearch("Lunch") }
        compose.onNodeWithText("Tea").assertExists()
        compose.onNodeWithText("Clear all").performClick()
        compose.onNodeWithText("No recent searches").assertExists()
        compose.runOnIdle { model.filter(TransactionFilters(categories = setOf("Shopping"))) }
        compose.onAllNodes(hasContentDescription("SM Supermarket", substring = true) and hasContentDescription("expense", substring = true)).onLast().assertExists()
    }

    @Test fun bulkSelectionKeepsRowHeightAndUsesIconActions() {
        val source = DemoTransactions()
        val model = TransactionsModel(source, DemoLedger(source))
        compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
        compose.waitUntil { model.state.value.rows.isNotEmpty() }
        val row = compose.onNode(hasContentDescription("SM Supermarket", substring = true) and hasContentDescription("expense", substring = true))
        val height = row.fetchSemanticsNode().boundsInRoot.height
        row.performTouchInput { longClick() }
        compose.onNodeWithText("1").assertExists()
        compose.onNodeWithText("1 selected").assertDoesNotExist()
        assertEquals(height, row.fetchSemanticsNode().boundsInRoot.height)
        compose.onNodeWithContentDescription("Select all").performClick()
        compose.onNodeWithContentDescription("Clear all").performClick()
        compose.onNodeWithContentDescription("Cancel selection").assertDoesNotExist()
    }

    @Test fun submittedSearchCanConfirmBySwipeAndKeepRowUsable() {
        val title = "[TEST] Search swipe"
        val source = DemoTransactions(listOf(Transaction(
            id = 1, title = title, amountMinor = 10000, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Other",
            occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1,
        )))
        val model = TransactionsModel(source, DemoLedger(source))
        compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
        compose.onNode(hasSetTextAction()).performClick()
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("Search swipe")
        compose.onAllNodes(hasSetTextAction()).onLast().performImeAction()
        compose.onNodeWithText("All").assertExists()
        val row = compose.onNode(hasContentDescription(title, substring = true) and hasContentDescription("expense", substring = true))
        row.performTouchInput { swipeRight() }
        compose.waitUntil(5_000) {
            runBlocking { source.byId(1)?.status == TransactionStatus.CONFIRMED }
        }
        row.assert(hasContentDescription("Confirmed", substring = true))
        row.performTouchInput { swipeLeft() }
        compose.onNodeWithText("Delete transaction?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        row.assertExists()
        assertEquals("Search swipe", model.state.value.query)
    }
}

