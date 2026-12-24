package ph.notifly.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Clock

@RunWith(AndroidJUnit4::class)
class ApprovedPolishUiTest {
    @get:Rule val compose = createComposeRule()
    // KoinApplication reuses a Koin that an earlier test left running.
    @Before fun stopLeftoverKoin() = stopKoin()

    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(state.value).also { state.value = it }
    })

    @Test fun hiddenDraftAmountsStayOutOfVisibleAndMergedAccessibilityText() {
        val preferences = preferences()
        runBlocking { preferences.setHideAmounts(true) }
        val source = DemoTransactions(emptyList())
        val ledger = object : LedgerRepository by DemoLedger(source) {
            override fun observeDrafts() = flowOf(listOf(CapturedDraft(id = 71, title = "[TEST] Private draft",
                amountMinor = 123_456, type = TransactionType.EXPENSE, inbound = false,
                occurredAt = Clock.System.now(), sourceApp = "test.wallet", accountHint = "4821")))
        }
        val model = LedgerSettingsModel(ledger, DemoAllowList(), source, preferences)
        try {
            compose.setContent { NotiflyTheme { AccountReviewScreen(model) } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("Amount hidden").assertExists()
            compose.onNodeWithText("test.wallet · Expense · Ending 4821", substring = true).assertExists()
            compose.onNodeWithContentDescription("[TEST] Private draft, Amount hidden", substring = true)
                .assert(hasContentDescription("Amount hidden", substring = true))
            compose.onNode(hasText(money(123_456), substring = true)).assertDoesNotExist()
            compose.onNode(hasContentDescription(money(123_456), substring = true)).assertDoesNotExist()
            runBlocking { preferences.setHideAmounts(false) }
            compose.waitUntil { !model.state.value.hideAmounts }
            compose.onNodeWithText(money(123_456)).assertExists()
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun categoryBudgetsFollowTheSameHidePreference() {
        val preferences = preferences()
        runBlocking { preferences.setHideAmounts(true) }
        val ledger = DemoLedger(DemoTransactions(emptyList()))
        runBlocking { ledger.saveCategory(Category(name = "[TEST] Budget", type = TransactionType.EXPENSE, budgetMinor = 654_321)) }
        val model = LedgerSettingsModel(ledger, DemoAllowList(), preferences = preferences)
        try {
            compose.setContent { NotiflyTheme { CategoriesScreen(model) } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("Monthly budget · Amount hidden").assertExists()
            compose.onNode(hasText(money(654_321), substring = true)).assertDoesNotExist()
            runBlocking { preferences.setHideAmounts(false) }
            compose.waitUntil { !model.state.value.hideAmounts }
            compose.onNodeWithText("Monthly budget · ${money(654_321)}").assertExists()
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun hiddenDebtCreditOpensNeutralAndRequiresAnExplicitBoundedAmount() {
        val data = DemoDataModel.Data(589)
        val preferences = preferences()
        val id = runBlocking {
            preferences.setHideAmounts(true)
            data.transactions.upsert(Transaction(title = "[TEST] private credit", amountMinor = 12_345,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
                occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1))
        }
        val model = DebtsModel(data.debts, data.transactions, data.ledger, preferences)
        try {
            compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) {
                DebtDetailScreen(model, model.state.collectAsState().value, 3)
            } } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("Link existing").performClick()
            compose.onAllNodes(hasScrollToIndexAction()).onLast().performScrollToNode(hasText("Search all history"))
            compose.onNodeWithText("Search all history").performClick()
            compose.onNodeWithText("Search expenses").performTextInput("[TEST] private credit")
            compose.onNode(hasText("[TEST] private credit") and !hasSetTextAction()).assertIsDisplayed()
            compose.onAllNodes(hasText("Link") and hasClickAction()).onLast().performClick()
            compose.onNodeWithText("Amount to count")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
            compose.onNodeWithText("Enter an amount above zero.").assertDoesNotExist()
            compose.onAllNodes(hasText("Link") and hasClickAction()).onLast().assertIsNotEnabled()
            assertFalse(runBlocking { data.debts.observePayments().first().any { it.transactionId == id } })
            compose.onNodeWithText("Amount to count").performTextInput("123.46")
            compose.onNodeWithText("Enter at most the transaction amount.").assertExists()
            compose.onAllNodes(hasText("Link") and hasClickAction()).onLast().assertIsNotEnabled()
            compose.onNodeWithText("Amount to count").performTextReplacement("51.25")
            compose.onAllNodes(hasText("Link") and hasClickAction()).onLast().assertIsEnabled().performClick()
            compose.waitUntil { runBlocking { data.debts.observePayments().first().any { it.transactionId == id } } }
            assertEquals(5_125L, runBlocking { data.debts.observePayments().first().single { it.transactionId == id }.creditedMinor })
            assertEquals(TransactionStatus.NEEDS_REVIEW, runBlocking { data.transactions.byId(id)!!.status })
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun categoryRefreshFailureKeepsTypedEditsAndOffersRetry() {
        val failure = MutableStateFlow(false)
        val base = DemoLedger(DemoTransactions(emptyList()))
        val ledger = object : LedgerRepository by base {
            override fun observeCategories() = combine(base.observeCategories(), failure) { rows, failed ->
                check(!failed) { "[TEST] read fault" }
                rows
            }
        }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        try {
            compose.setContent { NotiflyTheme { CategoryEditorScreen(model, 0, TransactionType.EXPENSE) } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("Name").performTextInput("[TEST] retained category")
            compose.runOnIdle { failure.value = true }
            compose.waitUntil { model.readState.value.failed }
            compose.onNodeWithText("Couldn't refresh. What you see may be out of date.").assertIsDisplayed()
            compose.onNodeWithText("[TEST] retained category").assertExists()
            compose.runOnIdle { failure.value = false }
            compose.onNodeWithText("Try again").performClick()
            compose.waitUntil { !model.readState.value.failed }
            compose.onNodeWithText("[TEST] retained category").assertExists()
            compose.onNodeWithText("Couldn't refresh. What you see may be out of date.").assertDoesNotExist()
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun absentGoalHasRecoveryOnlyAfterSuccessfulLoading() {
        val model = GoalsModel(DemoGoals(), DemoLedger(DemoTransactions()), preferences())
        try {
            compose.setContent { NotiflyTheme {
                GoalDetailScreen(model, model.state.collectAsState().value, Long.MAX_VALUE, false)
            } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("This goal is gone.").assertIsDisplayed()
            compose.onNodeWithText("Back to Goals").assertIsDisplayed()
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun absentAccountAndCategoryDoNotTurnAReadFailureIntoDeletion() {
        val failure = MutableStateFlow(false)
        val base = DemoLedger(DemoTransactions(emptyList()))
        val ledger = object : LedgerRepository by base {
            override fun observeAccounts() = combine(base.observeAccounts(), failure) { rows, failed ->
                check(!failed) { "[TEST] read fault" }
                rows
            }
        }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        var category by mutableStateOf(false)
        try {
            compose.setContent { NotiflyTheme {
                if (category) CategoryEditorScreen(model, Long.MAX_VALUE, TransactionType.EXPENSE)
                else AccountEditorScreen(model, Long.MAX_VALUE)
            } }
            compose.waitUntil { model.state.value.loaded }
            compose.onNodeWithText("This account is gone.").assertIsDisplayed()
            compose.onNodeWithText("Back to Accounts").assertIsDisplayed()
            compose.runOnIdle { failure.value = true }
            compose.waitUntil { model.readState.value.failed }
            compose.onNodeWithText("Couldn't load this").assertIsDisplayed()
            compose.onNodeWithText("This account is gone.").assertDoesNotExist()
            compose.runOnIdle { failure.value = false }
            compose.onNodeWithText("Try again").performClick()
            compose.waitUntil { !model.readState.value.failed }
            compose.onNodeWithText("This account is gone.").assertIsDisplayed()
            compose.runOnIdle { category = true }
            compose.onNodeWithText("This category is gone.").assertIsDisplayed()
            compose.onNodeWithText("Back to Categories").assertIsDisplayed()
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun sectionTitleExposesHeadingSemantics() {
        compose.setContent { NotiflyTheme { SectionHeader("[TEST] Recent") } }
        compose.onNodeWithText("[TEST] Recent")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun emptyLogFilterNamesTheFilterAndCanReturnToAll() {
        val preferences = preferences()
        val model = LogModel(DemoCaptures(), preferences)
        try {
            compose.setContent {
                org.koin.compose.KoinApplication(application = {
                    modules(org.koin.dsl.module { single { preferences } })
                }) { NotiflyTheme { LogScreen(model) } }
            }
            compose.waitUntil { model.readState.value.loaded }
            compose.runOnIdle { model.filter(CaptureResult.BILL) }
            compose.waitUntil { model.state.value.filter == CaptureResult.BILL }
            compose.onNodeWithText("No bill captures").assertIsDisplayed()
            compose.onNodeWithText("Try another result type.").assertIsDisplayed()
            compose.onNodeWithText("Nothing here yet").assertDoesNotExist()
            compose.onNodeWithText("Show all").performClick()
            compose.waitUntil { model.state.value.filter == null }
            compose.onNodeWithText("No bill captures").assertDoesNotExist()
            assertEquals(3, model.state.value.captures.size)
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun passwordMismatchIsExplainedAfterTypingAndNeverEnablesAnInvalidBackup() {
        var continued = false
        compose.setContent { NotiflyTheme { BackupPasswordDialog(true, {}, { _, _ -> continued = true }) } }
        compose.onNodeWithText("Passwords don't match.").assertDoesNotExist()
        compose.onNodeWithText("Choose file").assertIsNotEnabled()
        compose.onNodeWithText("Backup password").performTextInput("test-password-123")
        compose.onNodeWithText("Confirm password").performTextInput("test-password-124")
        compose.onNodeWithText("Passwords don't match.").assertExists()
        compose.onNodeWithText("Choose file").assertIsNotEnabled()
        compose.onNodeWithText("Confirm password").performTextReplacement("test-password-123")
        compose.onNodeWithText("Passwords don't match.").assertDoesNotExist()
        compose.onNodeWithText("Choose file").assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(continued) }
    }
}
