package ph.notifly.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.time.Instant

@RunWith(AndroidJUnit4::class)
class ExceptionReviewUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val at = Instant.parse("2026-01-01T10:00:00Z")

    @Test fun lightQueueCorrectionsAndDuplicateExclusions() = exercise(ThemeMode.LIGHT, 1f)
    @Test fun darkLargeTextQueueCorrectionsAndDuplicateExclusions() = exercise(ThemeMode.DARK, 1.5f)

    @Test fun changingExceptionFiltersRestoresThePreviousReviewPosition() {
        val source = DemoTransactions((1L..30L).map { id -> Transaction(id = id, title = "[TEST] Row$id", amountMinor = 100,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = at,
            sourceApp = null, captureId = null, accountId = 1) })
        val ledger = object : LedgerRepository by DemoLedger(source) {
            override fun observeDrafts() = MutableStateFlow(emptyList<CapturedDraft>())
        }
        val model = TransactionsModel(source, ledger, initialFilters = TransactionFilters(needsReview = true))
        compose.setContent { NotiflyTheme { Surface { TransactionsScreen(model) } } }
        compose.waitUntil(5_000) { model.state.value.rows.size == 30 }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(15)
        compose.onNodeWithContentDescription("[TEST] Row15,", substring = true).assertIsDisplayed()
        val position = compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        compose.onNodeWithText("Account issues").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.reviewFilter == ReviewFilter.ACCOUNTS && model.state.value.rows.isEmpty() }
        compose.onNodeWithText("All in review").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.rows.size == 30 }
        val restored = compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        assertEquals("Review position after switching filters", position, restored, 0.01f)
        compose.onNodeWithContentDescription("[TEST] Row15,", substring = true).assertIsDisplayed()
    }

    private fun exercise(theme: ThemeMode, scale: Float) {
        fun row(id: Long, title: String) = Transaction(id = id, title = title, amountMinor = 1_234,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
            occurredAt = at, sourceApp = null, captureId = null, accountId = 1)
        val reference = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "[TEST] duplicate reference"))
        val source = DemoTransactions(listOf(row(1, "[TEST] Ordinary draft"),
            row(2, "[TEST] Duplicate A").copy(identifiers = reference),
            row(3, "[TEST] Duplicate B").copy(identifiers = reference, status = TransactionStatus.DUPLICATE)))
        val drafts = MutableStateFlow(listOf(CapturedDraft(1, title = "[TEST] Missing account", amountMinor = 2_345,
            type = TransactionType.EXPENSE, inbound = false, occurredAt = at, sourceApp = "[TEST] capture")))
        val base = DemoLedger(source)
        val ledger = object : LedgerRepository by base {
            override fun observeDrafts() = drafts
            override suspend fun deleteDraft(id: Long) { drafts.value = drafts.value.filterNot { it.id == id } }
        }
        val model = TransactionsModel(source, ledger, initialFilters = TransactionFilters(needsReview = true))
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                NotiflyTheme(themeMode = theme) { Surface { TransactionsScreen(model) } }
            }
        }
        compose.waitUntil(5_000) { model.state.value.rows.size == 4 && model.bulkCategories.value.isNotEmpty() }
        compose.onNodeWithText("Account issues").performScrollTo().performClick()
        compose.onNodeWithContentDescription("[TEST] Missing account,", substring = true).assertExists().performClick()
        compose.onNodeWithText("Amount (PHP)").performScrollTo().performTextReplacement("67.89")
        compose.onNodeWithText("Possible duplicates").performScrollTo().performClick()
        compose.onNodeWithText("Discard corrections?").assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Choose an account").performScrollTo().performClick()
        val account = runBlocking { ledger.observeAccounts().first().first { !it.archived } }
        compose.onNodeWithText(account.name).performClick()
        capture("${theme.name.lowercase()}-correction")
        compose.onNodeWithText("Save corrections").performScrollTo().performClick()
        compose.waitUntil(5_000) { drafts.value.isEmpty() && model.correction == null }
        val saved = runBlocking { source.observeAll().first().single { it.title == "[TEST] Missing account" } }
        assertEquals(6_789L, saved.amountMinor)
        assertEquals(TransactionStatus.NEEDS_REVIEW, saved.status)
        compose.onNodeWithText("All in review").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.state.value.rows.size == 4 }
        capture("${theme.name.lowercase()}-queue")
        val ordinary = hasContentDescription("[TEST] Ordinary draft,", substring = true)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(ordinary)
        compose.onNode(ordinary).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Select all").performClick()
        compose.onNodeWithContentDescription("Confirm selected transactions").performClick()
        compose.onNodeWithText("Confirm 2 transactions?").assertExists()
        compose.onNodeWithText("2 possible duplicates excluded. Review their groups individually.").assertExists()
        capture("${theme.name.lowercase()}-batch", dialog = true)
        compose.onNodeWithText("Confirm", useUnmergedTree = true).performClick()
        compose.waitUntil(5_000) { runBlocking { source.observeAll().first().count { it.status == TransactionStatus.CONFIRMED } == 2 } }
        assertTrue(runBlocking { source.observeAll().first().filter { it.id in setOf(2L, 3L) }.none { it.status == TransactionStatus.CONFIRMED } })
    }

    private fun capture(name: String, dialog: Boolean = false) {
        compose.waitForIdle()
        val run = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(run.matches(Regex("[A-Za-z0-9_-]+")))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.getExternalFilesDir(null), "evidence/$run").apply { mkdirs() }
        val image = if (dialog) checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            else compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
