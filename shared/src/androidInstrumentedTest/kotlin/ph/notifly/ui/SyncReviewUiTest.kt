package ph.notifly.ui

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.appPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.SyncReviewRepository
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode

@RunWith(AndroidJUnit4::class)
class SyncReviewUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val at = Instant.parse("2026-01-02T04:00:00Z")

    private fun content(title: String, amount: Long, type: TransactionType = TransactionType.EXPENSE) =
        SyncContent(title, amount, "PHP", type, "Food", at.toEpochMilliseconds(), 0)
    private fun mine(id: Long, title: String, amount: Long) = Transaction(id = id, title = title, amountMinor = amount, type = TransactionType.EXPENSE,
        status = TransactionStatus.CONFIRMED, category = "Food", occurredAt = at, sourceApp = null, captureId = null, accountId = 1)

    private class FakeReviews(items: List<SyncReviewItem>, merge: MergePreview?) : SyncReviewRepository {
        val items = MutableStateFlow(items)
        val merge = MutableStateFlow(merge)
        val calls = mutableListOf<String>()
        var refuse: String? = null
        private fun decided(call: String, gone: List<SyncReviewItem>) {
            refuse?.let { throw IllegalArgumentException(it) }
            calls += call; items.update { it - gone.toSet() }
        }
        override fun observeItems() = items
        override fun observeMerge() = merge
        override suspend fun approveMerge(expected: MergePreview, linkMatches: Boolean) { calls += "merge $linkMatches"; merge.value = null }
        override suspend fun accept(items: List<SyncReviewItem>, accountId: Long, toAccountId: Long?) = decided("accept ${items.map { it.id }} $accountId $toAccountId", items)
        override suspend fun discard(items: List<SyncReviewItem>) = decided("ignore ${items.map { it.id }}", items)
        override suspend fun useTheirs(item: SyncReviewItem, toAccountId: Long?) = decided("theirs ${item.id}", listOf(item))
        override suspend fun keepMine(item: SyncReviewItem) = decided("mine ${item.id}", listOf(item))
    }

    private fun start(dark: Boolean = false, fontScale: Float = 1f, merge: MergePreview? = null): FakeReviews {
        val reviews = FakeReviews(listOf(
            SyncReviewItem(1, 11, SyncReviewKind.BOTH_CHANGED, content("[TEST] Groceries", 125_000), mine(1, "[TEST] Groceries", 98_000)),
            SyncReviewItem(2, 12, SyncReviewKind.DELETED, null, mine(2, "[TEST] Coffee", 18_000)),
            SyncReviewItem(3, 13, SyncReviewKind.NEW, content("[TEST] Taxi", 24_000), null, possibleDuplicate = "[TEST] Ride home"),
            SyncReviewItem(4, 14, SyncReviewKind.NEW, content("[TEST] Lunch", 32_000), null),
            SyncReviewItem(5, 15, SyncReviewKind.NEW, content("[TEST] Bank to wallet", 100_000, TransactionType.TRANSFER).copy(feeMinor = 1_500), null),
        ), merge)
        val ledger = DemoLedger(DemoTransactions())
        val preferences = appPreferences(ApplicationProvider.getApplicationContext())
        runBlocking { preferences.setHideAmounts(false) }
        val model = SyncReviewModel(reviews, ledger, preferences)
        compose.setContent {
            val density = LocalDensity.current
            val attention by remember { reviews.observeAttention() }.collectAsState(SyncAttention())
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale), LocalSyncAttention provides attention) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) { Surface { Column { SyncAttentionLine {}; SyncReviewScreen(model) } } }
            }
        }
        val first = if (merge == null) "[TEST] Groceries" else "Check your first sync"
        compose.waitUntil(5_000) { compose.onAllNodesWithText(first).fetchSemanticsNodes().isNotEmpty() }
        return reviews
    }

    private fun capture(name: String) {
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]+")))
        val directory = File(ApplicationProvider.getApplicationContext<android.content.Context>().getExternalFilesDir(null), "evidence/$runId").apply { mkdirs() }
        compose.waitForIdle()
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(directory, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun differenceShowsBothAmountsAndSendsOneDecision() {
        val reviews = start()
        compose.onNodeWithText("2 transactions need reconciliation").assertExists()
        capture("sync-review-light")
        compose.onNodeWithText("[TEST] Groceries").performClick()
        compose.onNodeWithText("This phone: ₱980.00").assertExists()
        compose.onNodeWithText("Other device: ₱1,250.00").assertExists()
        compose.onNodeWithText("Title").assertDoesNotExist()
        capture("sync-difference-light")
        compose.onNodeWithText("Keep this phone's version").performClick()
        compose.waitUntil(5_000) { reviews.calls == listOf("mine 1") }
        compose.onNodeWithText("Decide later").assertDoesNotExist()
    }

    @Test fun refusedDecisionKeepsTheDialogOpen() {
        val reviews = start()
        reviews.refuse = "[TEST] linked"
        compose.onNodeWithText("[TEST] Coffee").performClick()
        compose.onNodeWithText("Delete on this phone").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("[TEST] linked").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Decide later").assertIsDisplayed()
        assertTrue(reviews.calls.isEmpty())
    }

    @Test fun bulkAddShowsTotalsAndSkipsTransfers() {
        val reviews = start(dark = true)
        compose.onNodeWithText("Select all").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Add selected to an account").performClick()
        compose.onNodeWithText("Expenses: ₱560.00", substring = true).assertExists()
        compose.onNodeWithText("1 transfer is skipped", substring = true).assertExists()
        capture("sync-bulk-dark")
        compose.onNodeWithText("Add").assertIsNotEnabled()
        assertTrue(reviews.calls.isEmpty())
    }

    @Test fun ignoringAsksFirst() {
        val reviews = start()
        compose.onNodeWithText("[TEST] Taxi", substring = true).performScrollTo().performClick()
        compose.onNodeWithText("Possible duplicate of [TEST] Ride home", substring = true).assertExists()
        capture("sync-incoming-light")
        compose.onNodeWithText("Ignore").performClick()
        compose.onNodeWithText("Ignore 1 transaction?").assertExists()
        compose.onNodeWithText("Ignore").performClick()
        compose.waitUntil(5_000) { reviews.calls == listOf("ignore [3]") }
    }

    @Test fun incomingTransferShowsItsFee() {
        start()
        compose.onNodeWithText("[TEST] Bank to wallet").performScrollTo().performClick()
        compose.onNodeWithText("Fee: ₱15.00").assertExists()
    }

    @Test fun mergePreviewCountsMatchesKeptSeparate() {
        val linked = MergePreview(1, at.toEpochMilliseconds(), at.toEpochMilliseconds(), 0, 30_000, 2, 1, 0)
        val reviews = start(merge = linked.copy(separate = linked.copy(uploads = 2, outMinor = 130_000, incoming = 3)))
        compose.onNodeWithText("₱300.00", substring = true).assertExists()
        compose.onNode(isToggleable() and hasText("identical", substring = true, ignoreCase = true)).performScrollTo().performClick()
        compose.onNodeWithText("₱1,300.00", substring = true).assertExists()
        compose.onNodeWithText("Start syncing").performScrollTo().performClick()
        compose.waitUntil(5_000) { reviews.calls == listOf("merge false") }
    }

    @Test fun mergePreviewAtLargeText() {
        val reviews = start(fontScale = 2f, merge = MergePreview(40, at.toEpochMilliseconds(), at.toEpochMilliseconds(), 500_000, null, 3, 2, 2))
        compose.onNodeWithText("Total exceeds the supported range", substring = true).assertExists()
        capture("sync-merge-large")
        compose.onNodeWithText("Start syncing").performScrollTo().performClick()
        compose.waitUntil(5_000) { reviews.calls == listOf("merge true") }
    }
}
