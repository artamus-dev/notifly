package ph.notifly.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.time.Instant

@RunWith(AndroidJUnit4::class)
class DuplicateReviewUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun threeCandidatesRequireExplicitChoiceAndConfirmationInLightTheme() = check(ThemeMode.LIGHT, 1f)
    @Test fun threeCandidatesRemainUsableInDarkThemeAtLargeText() = check(ThemeMode.DARK, 1.5f)

    @Test fun confirmedMemberOpensItsEditorAndCanStillReviewTheGroup() {
        val source = DemoTransactions(emptyList())
        val ids = listOf(TransactionStatus.CONFIRMED, TransactionStatus.NEEDS_REVIEW).map { status -> runBlocking {
            source.upsert(Transaction(title = "[TEST] Original", amountMinor = 12_345, type = TransactionType.EXPENSE, status = status,
                category = "Other", occurredAt = Instant.fromEpochMilliseconds(1_700_000_000_000), sourceApp = null, captureId = null,
                accountId = 1, identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "TEST/001"))))
        } }
        val model = EditorModel(source, ids.first(), ledger = DemoLedger(source), apps = DemoAllowList())
        compose.setContent { NotiflyTheme { EditorScreen(model) } }
        compose.waitUntil(15_000) { model.state.value.duplicateCandidates.size == 2 }
        compose.onNodeWithText("Edit transaction").assertIsDisplayed()
        compose.onNodeWithText("Review duplicates").performScrollTo().performClick()
        compose.onNodeWithText("Choose which transaction to keep").assertIsDisplayed()
        compose.runOnIdle { assertEquals(TransactionStatus.DUPLICATE, runBlocking { source.byId(ids.last()) }!!.status) }
    }

    @Test fun backFromAConfirmedMembersReviewReturnsToItsDetails() {
        val source = DemoTransactions(emptyList())
        val ids = listOf(TransactionStatus.CONFIRMED, TransactionStatus.NEEDS_REVIEW).map { status -> runBlocking {
            source.upsert(Transaction(title = "[TEST] Original", amountMinor = 12_345, type = TransactionType.EXPENSE, status = status,
                category = "Other", occurredAt = Instant.fromEpochMilliseconds(1_700_000_000_000), sourceApp = null, captureId = null,
                accountId = 1, identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "TEST/001"))))
        } }
        val model = EditorModel(source, ids.first(), ledger = DemoLedger(source), apps = DemoAllowList())
        var exits = 0
        compose.setContent { NotiflyTheme { EditorDestination("Edit transaction", SnackbarHostState(), model, emptyMap()) { exits++ } } }
        compose.waitUntil(15_000) { model.state.value.duplicateCandidates.size == 2 }
        fun openReview() {
            compose.onNodeWithText("Review duplicates").performScrollTo().performClick()
            compose.onNodeWithText("Choose which transaction to keep").assertIsDisplayed()
            compose.onNodeWithText("Review duplicates").assertIsDisplayed()
        }
        openReview()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Edit transaction").assertIsDisplayed()
        openReview()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Edit transaction").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, exits) }
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle { assertEquals(1, exits) }
    }

    private fun check(theme: ThemeMode, fontScale: Float) {
        val candidates = (1L..3L).map { id -> Transaction(id = id, title = "[TEST] Candidate $id", amountMinor = 12_345,
            type = TransactionType.EXPENSE, status = if (id == 1L) TransactionStatus.CONFIRMED else TransactionStatus.DUPLICATE,
            category = "Other", occurredAt = Instant.fromEpochMilliseconds(1_700_000_000_000),
            sourceApp = "test.bank.$id", captureId = id, accountId = 1,
            identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "TEST/001"))) }
        var resolved: Pair<Long, Set<Long>>? = null
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = theme) {
                    DuplicateReview(EditorState(original = candidates.first(), duplicateCandidates = candidates,
                        accounts = listOf(Account(1, "[TEST] Wallet", AccountType.WALLET))), emptyMap()) { id, ids -> resolved = id to ids }
                }
            }
        }
        compose.onNode(hasContentDescription("[TEST] Candidate 3", substring = true)).performScrollTo().performClick()
        compose.onNodeWithText("Keep selected transaction").performClick()
        compose.onNodeWithText("Keep this transaction?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(null, resolved) }
        compose.onNodeWithText("Keep selected transaction").performClick()
        compose.onNodeWithText("Keep and delete others").performClick()
        compose.runOnIdle { assertEquals(3L to setOf(1L, 2L, 3L), resolved) }
    }
}
