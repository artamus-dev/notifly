package ph.notifly.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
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

    private fun attachmentFlow(dark: Boolean) {
        val now = Clock.System.now()
        val today = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val candidate = Transaction(id = 50, title = "[TEST] Candidate", amountMinor = 500,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "",
            occurredAt = now, sourceApp = null, captureId = null, accountId = 1)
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
        compose.waitUntil(5_000) { model.state.value.progress(3)?.countPending == 1 }
        assertEquals(TransactionStatus.NEEDS_REVIEW, runBlocking { transactions.byId(50) }!!.status)
        compose.onNodeWithText("In review (1)").assertExists()
        runBlocking { transactions.upsert(transactions.byId(50)!!.copy(status = TransactionStatus.CONFIRMED)) }
        compose.waitUntil(5_000) { model.state.value.progress(3)?.countDone == 1 }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Counted (1)"))
        compose.onNodeWithText("Counted (1)").assertExists()
        runBlocking { transactions.delete(50) }
        compose.waitUntil(5_000) { model.state.value.progress(3)?.countDone == 0 }
    }
}
