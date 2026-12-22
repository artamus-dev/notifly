package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.time.Instant

private const val GCASH = "com.globe.gcash.android"
private const val MAYA = "com.paymaya"
private const val DRAFT_TITLE = "Purchase awaiting account assignment"

/** The account part of a merchant rule, and the note shown when history used several accounts equally. */
@RunWith(AndroidJUnit4::class)
class MerchantRuleAccountUiTest {
    @get:Rule val compose = createComposeRule()
    private val labels = mapOf(GCASH to "GCash", MAYA to "Maya")
    private val rules = DemoMerchantRules()

    private fun saved() = rules.observe().value

    private fun show(dark: Boolean = false, fontScale: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) { content() }
            }
        }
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

    private fun scrollTo(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(matcher)
        return compose.onNode(matcher)
    }

    private fun option(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(isPopup()))

    private fun choose(field: String, label: String) {
        scrollTo(hasText(field)).performClick()
        option(label).performScrollTo().performClick()
    }

    private fun rulesModel(vararg extra: Account): MerchantRulesModel {
        val transactions = DemoTransactions(emptyList())
        val ledger = DemoLedger(transactions)
        runBlocking { extra.forEach { ledger.saveAccount(it) } }
        return MerchantRulesModel(rules, ledger, transactions)
    }

    private fun accountRule(accountId: Long) = MerchantRule(pattern = "sample diner", match = MerchantMatch.EXACT,
        type = TransactionType.EXPENSE, categoryId = 1, source = MerchantRuleSource.MANUAL, accountId = accountId, sourceApp = MAYA)

    @Test fun ruleNamesOnlyAnOpenAccountLinkedToTheApp() = nameAccount(dark = false, fontScale = 1f)
    @Test fun ruleNamesOnlyAnOpenAccountLinkedToTheAppInDarkThemeAtLargeText() = nameAccount(dark = true, fontScale = 1.5f)

    private fun nameAccount(dark: Boolean, fontScale: Float) {
        val theme = if (dark) "dark-large" else "light"
        val model = rulesModel(Account(name = "Maya savings", type = AccountType.BANK, linkedApps = setOf(MAYA)),
            Account(name = "Closed Maya", type = AccountType.WALLET, linkedApps = setOf(MAYA), archived = true))
        show(dark, fontScale) { MerchantRuleEditorScreen(model, 0, labels) }
        compose.waitUntil(5000) { model.state.value.loaded }
        compose.onNode(hasSetTextAction() and hasText("Merchant name")).performTextInput("Sample Diner")
        choose("Category", "Food")
        compose.onNodeWithText("Account").assertDoesNotExist()
        choose("Account for app", "Maya")

        compose.onNodeWithText("Save rule").performClick()
        scrollTo(hasText("Choose an account.")).assertIsDisplayed()
        assertTrue(saved().isEmpty())
        capture("rule-account-error-$theme")

        scrollTo(hasText("Account")).performClick()
        option("Maya wallet").assertExists()
        option("Maya savings").assertExists()
        option("Closed Maya").assertDoesNotExist()
        option("GCash wallet").assertDoesNotExist()
        capture("rule-account-menu-$theme")
        option("Maya savings").performClick()
        compose.onNodeWithText("Choose an account.").assertDoesNotExist()
        capture("rule-account-chosen-$theme")

        compose.onNodeWithText("Save rule").performClick()
        compose.waitUntil(5000) { saved().isNotEmpty() }
        val rule = saved().single()
        assertEquals("sample diner", rule.pattern)
        assertEquals(MAYA, rule.sourceApp)
        assertEquals("Maya savings", model.state.value.accounts.single { it.id == rule.accountId }.name)
    }

    @Test fun changingTheAppClearsTheAccountAndNoneSavesNeither() {
        val id = runBlocking { rules.save(accountRule(2)) }
        val model = rulesModel()
        show { MerchantRuleEditorScreen(model, id, labels) }
        compose.waitUntil(5000) { model.state.value.loaded }
        scrollTo(hasText("Account")).assertTextContains("Maya wallet")
        choose("Account for app", "GCash")
        scrollTo(hasText("Account")).assertTextContains("Choose an account")
        choose("Account for app", "None")
        compose.onNodeWithText("Account").assertDoesNotExist()
        compose.onNodeWithText("Save rule").performClick()
        compose.waitUntil(5000) { saved().single().accountId == null }
        assertNull(saved().single().sourceApp)
    }

    @Test fun aClosedAccountIsFlaggedInTheListAndStillNamedInTheRule() {
        val id = runBlocking { rules.save(accountRule(2)) }
        val model = rulesModel(Account(2, "Maya wallet", AccountType.WALLET, linkedApps = setOf(MAYA), archived = true))
        var editing by mutableStateOf(false)
        show { if (editing) MerchantRuleEditorScreen(model, id, labels) else MerchantRulesScreen(model, labels) }
        compose.waitUntil(5000) { model.state.value.loaded }
        compose.onNodeWithText("Account unavailable", substring = true).assertIsDisplayed()
        capture("rule-account-unavailable")
        compose.runOnIdle { editing = true }
        scrollTo(hasText("Account")).assertTextContains("Maya wallet")
    }

    private fun draftEditor(vararg usedAccountIds: Long): EditorModel {
        val transactions = DemoTransactions(usedAccountIds.mapIndexed { index, accountId ->
            Transaction(id = index + 1L, title = DRAFT_TITLE, amountMinor = 10_000, type = TransactionType.EXPENSE,
                status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Instant.parse("2026-01-02T12:00:00Z"),
                sourceApp = MAYA, captureId = null, accountId = accountId)
        })
        val ledger = DemoLedger(transactions)
        // More than five options, so the picker shows its section headers.
        runBlocking { listOf("[TEST] A bank", "[TEST] B bank").forEach { ledger.saveAccount(Account(name = it, type = AccountType.BANK)) } }
        return EditorModel(transactions, 0, ledger = ledger, apps = DemoAllowList(), draftId = 1)
    }

    @Test fun tieListsBothAccountsFirstAndPreselectsNeither() = tie(dark = false, fontScale = 1f)
    @Test fun tieListsBothAccountsFirstAndPreselectsNeitherInDarkThemeAtLargeText() = tie(dark = true, fontScale = 1.5f)

    private fun tie(dark: Boolean, fontScale: Float) {
        val theme = if (dark) "dark-large" else "light"
        val note = "Used GCash wallet and Maya wallet equally. Pick one."
        val model = draftEditor(1, 2)
        show(dark, fontScale) { EditorScreen(model, labels) }
        compose.waitUntil(5000) { model.state.value.ready }
        scrollTo(hasText(note)).assertIsDisplayed().assertTextContains("Choose an account")
        compose.runOnIdle { assertNull(model.state.value.accountId) }
        capture("tie-note-$theme")

        compose.onNodeWithText(note).performClick()
        val tops = listOf("Suggested", "GCash wallet", "Maya wallet", "All accounts")
            .map { option(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        capture("tie-menu-$theme")
        option("Maya wallet").performClick()
        compose.runOnIdle { assertEquals(2L, model.state.value.accountId) }
        compose.onNodeWithText("Pick one.", substring = true).assertDoesNotExist()
    }

    @Test fun aThreeWayTieDoesNotNameTheAccounts() {
        val model = draftEditor(1, 2, 4)
        show { EditorScreen(model, labels) }
        compose.waitUntil(5000) { model.state.value.ready }
        scrollTo(hasText("Used several accounts equally. Pick one.")).assertIsDisplayed()
        compose.runOnIdle { assertNull(model.state.value.accountId) }
    }
}
