package ph.notifly.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import ph.notifly.domain.repository.AllowListRepository
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import org.junit.Assert.assertEquals
import kotlin.time.Clock

@RunWith(AndroidJUnit4::class)
class SplitTransactionUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun confirmedSplitKeepsTheExactTotal() = splitFlow(TransactionStatus.CONFIRMED)
    @Test fun reviewSplitDoesNotConfirmEitherRow() = splitFlow(TransactionStatus.NEEDS_REVIEW)

    @Test fun splitWaitsForLookups() {
        val row = Transaction(1, "[TEST] Loading split", 10_000, type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(),
            sourceApp = null, captureId = null, accountId = 1)
        val repository = DemoTransactions(listOf(row))
        val gate = CompletableDeferred<Unit>()
        val delegate = DemoAllowList()
        val apps = object : AllowListRepository by delegate {
            override fun observeAll() = flow { gate.await(); emitAll(delegate.observeAll()) }
        }
        val model = EditorModel(repository, 1, ledger = DemoLedger(repository), apps = apps)
        compose.setContent { NotiflyTheme { EditorScreen(model) } }
        compose.waitUntil(5_000) { model.state.value.original != null }
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Split transaction"))
        compose.onNodeWithText("Split transaction").assertIsNotEnabled()
        gate.complete(Unit)
        compose.waitUntil(5_000) { model.state.value.ready }
        compose.onNodeWithText("Split transaction").assertIsEnabled().performClick()
        compose.onNodeWithText("Amount to split off").performTextReplacement("25.00")
        compose.onNodeWithText("Split").assertIsEnabled()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(10_000L, runBlocking { repository.byId(1) }!!.amountMinor)
    }

    private fun splitFlow(status: TransactionStatus) {
        val row = Transaction(1, "[TEST] Split", 10_000, type = TransactionType.EXPENSE, status = status,
            category = "Other", occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1)
        val repository = DemoTransactions(listOf(row))
        val model = EditorModel(repository, 1, ledger = DemoLedger(repository), apps = DemoAllowList())
        compose.setContent { NotiflyTheme { EditorScreen(model) } }
        compose.waitUntil(5_000) { model.state.value.ready && model.state.value.loaded }
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Split transaction"))
        compose.onNodeWithText("Split transaction").performClick()
        compose.onNodeWithText("Amount to split off").performTextReplacement("100.00")
        compose.onNodeWithText("Split").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(10_000L, runBlocking { repository.byId(1) }!!.amountMinor)
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Split transaction"))
        compose.onNodeWithText("Split transaction").performClick()
        compose.onNodeWithText("Amount to split off").performTextReplacement("25.00")
        compose.onNodeWithText("Split").performClick()
        compose.waitUntil(5_000) { runBlocking { repository.byId(1) }?.amountMinor == 7_500L }
        assertEquals(2_500L, runBlocking { repository.byId(2) }!!.amountMinor)
        assertEquals(status, runBlocking { repository.byId(1) }!!.status)
        assertEquals(status, runBlocking { repository.byId(2) }!!.status)
    }
}
