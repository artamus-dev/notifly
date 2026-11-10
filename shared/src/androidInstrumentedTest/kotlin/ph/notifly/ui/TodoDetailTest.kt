package ph.notifly.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import kotlin.time.Clock

@RunWith(AndroidJUnit4::class)
class TodoDetailTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun attachmentKeepsReviewSeparateAndConfirmationUpdatesDetail() = attachmentFlow(false)
    @Test fun darkLargeTextAttachmentKeepsReviewSeparate() = attachmentFlow(true)
    @Test fun transferAttachmentCompletesTheTodo() = attachmentFlow(false, TransactionType.TRANSFER)
    @Test fun darkLargeTextTransferAttachmentCompletesTheTodo() = attachmentFlow(true, TransactionType.TRANSFER)

    private fun attachmentFlow(dark: Boolean, type: TransactionType = TransactionType.EXPENSE) {
        val now = Clock.System.now()
        val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val candidate = Transaction(id = 50, title = "[TEST] Candidate", amountMinor = 500,
            type = type, status = if (type == TransactionType.TRANSFER) TransactionStatus.CONFIRMED else TransactionStatus.NEEDS_REVIEW,
            category = "", occurredAt = now, sourceApp = null, captureId = null, accountId = 1,
            toAccountId = 2L.takeIf { type == TransactionType.TRANSFER }, feeMinor = if (type == TransactionType.TRANSFER) 100 else 0)
        val transactions = DemoTransactions(listOf(candidate))
        val planner = DemoPlanner()
        val prefs = AppPreferences(object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(state.value).also { state.value = it }
        })
        runBlocking {
            planner.saveTodo(Todo(3, "[TEST] Check", TodoPeriod.DAILY, startedOn = today, createdAt = now))
            prefs.setHideAmounts(false)
        }
        val model = PlannerModel(planner, transactions, DemoLedger(transactions), prefs)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (dark) 1.5f else 1f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) { TodoDetailScreen(model, 3, emptyMap()) }
            }
        }
        compose.waitUntil(5_000) { model.state.value.loaded }
        compose.onNodeWithText("Counted (0)").assertExists()
        compose.onNodeWithText("Attach existing transaction").performScrollTo().performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("[TEST] Candidate", substring = true))
        compose.onNodeWithContentDescription("[TEST] Candidate", substring = true).performClick()
        compose.onNodeWithText("Attach").performClick()
        if (type == TransactionType.EXPENSE) {
            compose.waitUntil(5_000) { model.state.value.progress(3)?.countPending == 1 }
            assertEquals(TransactionStatus.NEEDS_REVIEW, runBlocking { transactions.byId(50) }!!.status)
            compose.onNodeWithText("In review (1)").assertExists()
            runBlocking { transactions.upsert(transactions.byId(50)!!.copy(status = TransactionStatus.CONFIRMED)) }
        }
        compose.waitUntil(5_000) { model.state.value.progress(3)?.countDone == 1 }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Counted (1)"))
        compose.onNodeWithText("Counted (1)").assertExists()
        assertEquals(500L, model.state.value.progress(3)!!.doneMinor)
        assertTrue(model.state.value.progress(3)!!.doneByTag)
        compose.onNodeWithContentDescription("Remove [TEST] Candidate from mission").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.progress(3)?.countDone == 0 }
        assertEquals(null, runBlocking { transactions.byId(50) }!!.todoId)
        compose.onNodeWithContentDescription("Remove [TEST] Candidate from mission").assertDoesNotExist()
        runBlocking { transactions.delete(50) }
        compose.waitUntil(5_000) { model.state.value.progress(3)?.countDone == 0 }
    }

    @Test fun automaticallyMatchedRowHasNoRemoveAction() {
        val now = Clock.System.now()
        val day = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val rows = DemoTransactions(listOf(Transaction(id = 90, title = "[TEST] Automatic", amountMinor = 500,
            type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED, category = "", occurredAt = now,
            sourceApp = null, captureId = null, accountId = 1)))
        val planner = DemoPlanner()
        val prefs = AppPreferences(object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        })
        runBlocking { planner.saveTodo(Todo(9, "[TEST] Automatic mission", TodoPeriod.DAILY,
            kind = TodoKind.SPEND_COUNT, targetCount = 2, startedOn = day, createdAt = now)) }
        val model = PlannerModel(planner, rows, DemoLedger(rows), prefs)
        compose.setContent { NotiflyTheme { TodoDetailScreen(model, 9, emptyMap()) } }
        compose.waitUntil(5_000) { model.state.value.loaded }
        compose.onNodeWithText("Counted (1)").assertExists()
        compose.onNodeWithContentDescription("Remove [TEST] Automatic from mission").assertDoesNotExist()
    }

    @Test fun narrowLargeTextRowsStackVisibleAmounts() = stackedRows(hide = false)
    @Test fun narrowLargeTextRowsStackHiddenAmounts() = stackedRows(hide = true)

    // Below the stack width the amount moves under the supporting text so the title keeps its width.
    private fun stackedRows(hide: Boolean) {
        val title = "[TEST] A very long transaction title that names the merchant"
        val now = Clock.System.now()
        val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val transactions = DemoTransactions(listOf(Transaction(id = 60, title = title, amountMinor = 99_999_999_999L,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "",
            occurredAt = now, sourceApp = null, captureId = null, accountId = 1)))
        val planner = DemoPlanner()
        val prefs = AppPreferences(object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(state.value).also { state.value = it }
        })
        runBlocking {
            planner.saveTodo(Todo(4, "[TEST] Check", TodoPeriod.DAILY, startedOn = today, createdAt = now))
            prefs.setHideAmounts(hide)
        }
        val model = PlannerModel(planner, transactions, DemoLedger(transactions), prefs)
        var width by mutableStateOf(320.dp)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme { Box(Modifier.requiredWidth(width)) { TodoDetailScreen(model, 4, emptyMap()) } }
            }
        }
        compose.waitUntil(5_000) { model.state.value.loaded && model.state.value.hideAmounts == hide }
        compose.onNodeWithText("Attach existing transaction").performScrollTo().performClick()
        val row = hasContentDescription(title, substring = true)
        compose.onNode(hasScrollAction()).performScrollToNode(row)
        val description = compose.onNode(row).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single()
        assertEquals(hide, description.contains("Amount hidden"))
        if (hide) assertFalse(description, description.contains("999"))
        // Unmerged row children follow ListItem slots: avatar, title, supporting text, amount, then date and status.
        fun titleAndAmount() = compose.onNode(row, useUnmergedTree = true).fetchSemanticsNode().children.let { it[1].boundsInRoot to it[3].boundsInRoot }
        val (narrowTitle, narrowAmount) = titleAndAmount()
        assertTrue("$narrowAmount should sit under $narrowTitle", narrowAmount.left == narrowTitle.left && narrowAmount.top >= narrowTitle.bottom)
        compose.runOnIdle { width = 700.dp }
        compose.onNode(hasScrollAction()).performScrollToNode(row)
        val (wideTitle, wideAmount) = titleAndAmount()
        assertTrue("$wideAmount should trail $wideTitle", wideAmount.left >= wideTitle.right)
    }
}
