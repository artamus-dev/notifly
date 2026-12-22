package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.Rule
import org.junit.Test
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FeeInsightsUiTest {
    @get:Rule val compose = createComposeRule()

    private val today = LocalDate(2026, 3, 15)
    private fun at(day: Int) = LocalDate(2026, 3, day).atStartOfDayIn(TimeZone.currentSystemDefault())
    private fun row(id: Long, title: String, amount: Long, day: Int, account: Long, category: String, to: Long? = null) =
        Transaction(id = id, title = title, amountMinor = amount, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
            category = category, occurredAt = at(day), sourceApp = null, captureId = null, accountId = account, toAccountId = to)
    private val state = FeeInsightsState(LocalDate(2026, 3, 1), today, today,
        groups = listOf(FeeGroup(FeeKind.TRANSFER, listOf(row(1, "Transfer fee · [TEST] Savings top-up", 1_500, 12, 1, TRANSFER_FEES, 3))),
            FeeGroup(FeeKind.CARD, listOf(row(2, "[TEST] Annual fee", 250_000, 9, 2, "Card interest and fees"),
                row(3, "[TEST] Finance charge", 18_550, 5, 2, "Card interest and fees")))),
        planned = listOf(Debt(7, "[TEST] Salary loan", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN, principalMinor = 5_000_000,
            totalPayableMinor = 6_240_000, feeMinor = 50_000, createdAt = at(1))),
        categories = listOf("Card interest and fees"), accountNames = mapOf(1L to "[TEST] Payroll bank", 2L to "[TEST] Rewards card", 3L to "[TEST] Savings"),
        hideAmounts = false, loaded = true)
    private val opened = mutableListOf<String>()

    private fun show(state: FeeInsightsState, dark: Boolean = false, fontScale: Float = 1f) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                Surface(Modifier.fillMaxSize()) { Box(Modifier.testTag("fees-fixture")) { FeeInsightsContent(state, emptyMap(), {}, { opened += it }) } }
            }
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "fees-evidence/$runId").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use {
            check(compose.onNodeWithTag("fees-fixture").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun groupsExpandToTheirSourcesAndPlannedCostsStaySeparate() {
        show(state)
        compose.onNodeWithText(money(270_050)).assertIsDisplayed()
        capture("light-1.0")
        compose.onNodeWithText("[TEST] Finance charge", useUnmergedTree = true).assertDoesNotExist()
        compose.onNode(hasText("Card charges") and hasStateDescription("Collapsed")).performClick()
        compose.onNode(hasText("Card charges") and hasStateDescription("Expanded")).assertIsDisplayed()
        capture("light-1.0-expanded")
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasContentDescription("[TEST] Finance charge", substring = true))
        compose.onNodeWithContentDescription("[TEST] Finance charge", substring = true).performClick()
        list.performScrollToNode(hasText("[TEST] Salary loan"))
        compose.onNodeWithText("Fee ${money(50_000)} · interest ${money(1_190_000)}", substring = true).assertExists()
        compose.onNodeWithText("[TEST] Salary loan").performClick()
        list.performScrollToNode(hasText("Fee categories"))
        compose.onNodeWithText("Fee categories").performClick()
        assertEquals(listOf("edit/3", "debt/7", "categories"), opened)
    }

    @Test fun largeTextDarkAndHiddenAmounts() {
        show(state.copy(hideAmounts = true), dark = true, fontScale = 2f)
        compose.onNodeWithText(money(270_050)).assertDoesNotExist()
        capture("dark-2.0-hidden")
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("[TEST] Salary loan"))
        compose.onNodeWithText("Fee ${money(50_000)}", substring = true).assertDoesNotExist()
        capture("dark-2.0-hidden-planned")
    }

    @Test fun subCategoryFollowsAMarkedParentButKeepsItsOwnMark() {
        val ledger = DemoLedger(DemoTransactions())
        fun categories() = runBlocking { ledger.observeCategories().first() }
        val parent = categories().single { it.countsAsFees }
        val child = runBlocking { ledger.saveCategory(Category(name = "[TEST] Late fees", type = TransactionType.EXPENSE, parentId = parent.id)) }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        try {
            compose.setContent { NotiflyTheme { CategoryEditorScreen(model, child, TransactionType.EXPENSE) } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("On because it is on for ${parent.name}", useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("Name").performTextReplacement("[TEST] Penalties")
            compose.onNodeWithText("Save category").performClick()
            compose.waitUntil { categories().any { it.name == "[TEST] Penalties" } }
            val saved = categories().single { it.id == child }
            assertFalse(saved.countsAsFees)
            assertTrue(saved in feeCategories(categories()))
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun emptySpanExplainsHowToCountFees() {
        show(state.copy(groups = emptyList(), planned = emptyList(), categories = emptyList()))
        compose.onNodeWithText("No fees recorded for Mar 1 – Mar 15.").assertIsDisplayed()
        compose.onNodeWithText("None yet.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("No unpaid debt you owe has a fee or interest entered.").assertIsDisplayed()
        capture("light-empty")
    }
}
