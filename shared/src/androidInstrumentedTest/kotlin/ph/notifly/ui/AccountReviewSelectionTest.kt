package ph.notifly.ui

import android.view.KeyEvent
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.time.Instant

@RunWith(AndroidJUnit4::class)
class AccountReviewSelectionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val account = Account(1, "[TEST] wallet", AccountType.WALLET)
    private fun row(id: Long, accountId: Long = 1, status: TransactionStatus = TransactionStatus.NEEDS_REVIEW) =
        Transaction(id = id, title = "[TEST] row $id", amountMinor = 100, type = TransactionType.EXPENSE,
            status = status, category = "Other", occurredAt = Instant.parse("2026-01-02T12:00:00Z"),
            sourceApp = null, captureId = null, accountId = accountId)
    private var rows by mutableStateOf(listOf(row(1), row(2), row(3, status = TransactionStatus.CONFIRMED), row(4, accountId = 2)))
    private var deleted = emptySet<Long>()
    private var dismissed = false

    private fun start(dark: Boolean = false, fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    AccountSheet(AccountBalance(account, -100), rows, mapOf(1L to account.name), hidden = false, loaded = true,
                        dismiss = { dismissed = true }, open = {}, confirm = {}, details = {},
                        deleteReview = { ids, done -> deleted = ids; rows = rows.filterNot { it.id in ids }; done() },
                        adjust = { _, _ -> }, reset = {})
                }
            }
        }
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        val first = hasContentDescription("[TEST] row 1", substring = true) and
            hasContentDescription("Needs review · not counted", substring = true)
        compose.onNode(hasScrollAction()).performScrollToNode(first)
        compose.onNode(first).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("1 transactions selected").assertExists()
    }

    private fun capture(name: String) {
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]+")))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.getExternalFilesDir(null), "evidence/$runId").apply { mkdirs() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(700)
        compose.waitForIdle()
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(directory, "$name.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun selectAllConfirmsCountAndDeletesOnlyAccountReviewRows() = deleteSelection(false, 1f)
    @Test fun darkLargeTextSelectionAndConfirmation() = deleteSelection(true, 1.5f)

    private fun deleteSelection(dark: Boolean, fontScale: Float) {
        start(dark, fontScale)
        val theme = if (dark) "dark-large" else "light"
        compose.onNodeWithContentDescription("Select all").performClick()
        compose.onNodeWithContentDescription("2 transactions selected").assertExists()
        capture("account-selection-$theme")
        compose.onNodeWithContentDescription("Delete selected transactions").performClick()
        compose.onNodeWithText("Delete 2 transactions?").assertIsDisplayed()
        capture("account-delete-confirm-$theme")
        compose.runOnIdle { assertTrue(deleted.isEmpty()); assertEquals(4, rows.size) }
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("2 transactions selected").assertExists()
        compose.onNodeWithContentDescription("Delete selected transactions").performClick()
        compose.onNodeWithText("Delete", substring = false).performClick()
        compose.runOnIdle {
            assertEquals(setOf(1L, 2L), deleted)
            assertEquals(listOf(3L, 4L), rows.map { it.id })
            assertFalse(dismissed)
        }
        compose.onNodeWithContentDescription("Cancel selection").assertDoesNotExist()
        capture("account-deleted-$theme")
    }

    @Test fun backExitsSelectionWithoutDeletingOrClosingAccount() {
        start()
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        compose.waitUntil(5000) {
            compose.onAllNodesWithContentDescription("Cancel selection").fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("Adjust balance").assertExists()
        compose.runOnIdle { assertTrue(deleted.isEmpty()); assertEquals(4, rows.size); assertFalse(dismissed) }
    }

    @Test fun swipingDownWhileSelectingKeepsTheSelectionVisible() {
        start()
        repeat(2) { compose.onNode(hasScrollAction()).performTouchInput { swipeDown() } }
        compose.onNodeWithContentDescription("1 transactions selected").assertIsDisplayed()
        compose.runOnIdle { assertTrue(deleted.isEmpty()); assertFalse(dismissed) }
    }
}
