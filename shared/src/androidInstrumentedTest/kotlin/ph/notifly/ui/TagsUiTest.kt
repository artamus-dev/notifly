package ph.notifly.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Instant

@RunWith(AndroidJUnit4::class)
class TagsUiTest {
    @get:Rule val compose = createComposeRule()

    private fun repository() = DemoTransactions(listOf(Transaction(
        id = 1, title = "[TEST] Hotel", amountMinor = 250_000, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
        category = "Other", occurredAt = Instant.fromEpochMilliseconds(1_790_000_000_000), sourceApp = null, captureId = null, accountId = 1)))

    @Test fun detailsAddATagWithoutChangingTheTransaction() {
        val source = repository()
        val before = runBlocking { source.byId(1) }
        val model = EditorModel(source, 1, ledger = DemoLedger(source), apps = DemoAllowList())
        compose.setContent { NotiflyTheme { EditorScreen(model) } }
        compose.waitUntil { model.state.value.ready }
        compose.onNodeWithText("Add tags").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("[TEST] Trip")
        compose.onNodeWithText("Add").performClick()
        compose.waitUntil { runBlocking { source.observeTransactionTags().first()[1L].orEmpty().isNotEmpty() } }
        compose.onNode(hasText("[TEST] Trip") and isToggleable()).assertIsOn()
        compose.runOnIdle { check(runBlocking { source.byId(1) } == before) }
    }

    @Test fun settingsRenameAndDeleteExplainTheyLeaveTransactionsAlone() {
        val source = repository()
        val tag = runBlocking { source.createTag("[TEST] Trip").also { source.setTransactionTags(1, setOf(it)) } }
        val model = TagsModel(source)
        compose.setContent { NotiflyTheme { TagsScreen(model) } }
        compose.onNodeWithText("1 transaction").assertIsDisplayed()
        compose.onNodeWithContentDescription("Rename [TEST] Trip").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("[TEST] Japan")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil { runBlocking { source.observeTags().first().single().name } == "[TEST] Japan" }
        compose.onNodeWithContentDescription("Delete [TEST] Japan").performClick()
        compose.onNodeWithText("Removes the tag from 1 transaction", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil { runBlocking { source.observeTags().first().isEmpty() } }
        compose.runOnIdle { check(runBlocking { source.byId(1) } != null && tag > 0) }
    }
}
