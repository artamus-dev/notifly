package ph.notifly.ui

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

