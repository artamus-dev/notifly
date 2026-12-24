package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

@RunWith(AndroidJUnit4::class)
class ReviewQueueUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private fun capture(name: String, dialog: Boolean = false) {
        compose.waitForIdle()
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]+")))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.getExternalFilesDir(null), "evidence/$runId").apply { mkdirs() }
        // Compose's multi-window redraw can time out on a dialog above an otherwise empty Activity.
        val image = if (dialog) checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
            else compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
    private fun prefs() = AppPreferences(object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    })
    private fun drafts() = MutableStateFlow((1L..2L).map { CapturedDraft(id = it, title = "[TEST] Draft $it",
        amountMinor = 5_000, type = TransactionType.EXPENSE, inbound = false, occurredAt = Clock.System.now(), sourceApp = "[TEST] app") })
    private fun ledger(source: DemoTransactions, drafts: MutableStateFlow<List<CapturedDraft>>) = object : LedgerRepository by DemoLedger(source) {
        override fun observeDrafts() = drafts
        override suspend fun deleteDraft(id: Long) { drafts.value = drafts.value.filterNot { it.id == id } }
        override suspend fun confirmDraft(id: Long, transaction: Transaction): Long {
            val saved = source.upsert(transaction)
            deleteDraft(id)
            return saved
        }
    }
    // Review lists drafts with the transactions, and the demo ledger starts with one.
    private fun withoutDrafts(source: DemoTransactions, bills: DemoBills) = object : LedgerRepository by DemoLedger(source, bills) {
        override fun observeDrafts() = MutableStateFlow(emptyList<CapturedDraft>())
    }
    private fun chooseAccount(name: String) {
        compose.onNodeWithText("Choose an active account").performClick()
        compose.onNodeWithText(name).performClick()
    }

    @Test fun draftDeletePrunesMissingRowsAndCancellationKeepsData() {
        val source = DemoTransactions(emptyList())
        val drafts = drafts()
        val ledger = ledger(source, drafts)
        val model = LedgerSettingsModel(ledger, DemoAllowList(), source)
        compose.setContent { NotiflyTheme { AccountReviewScreen(model) } }
        compose.waitUntil(5_000) { model.state.value.loaded }
        compose.onNodeWithText("Select all").performScrollTo().performClick()
        compose.onNodeWithContentDescription("2 selected").assertExists()
        runBlocking { ledger.deleteDraft(2) }
        compose.waitUntil(5_000) { model.state.value.drafts.size == 1 }
        compose.onNodeWithContentDescription("1 selected").assertExists()
        compose.onNodeWithContentDescription("Delete selected drafts").performClick()
        compose.onNodeWithText("Delete 1 draft?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, drafts.value.size)
        compose.onNodeWithContentDescription("Delete selected drafts").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.waitUntil(5_000) { model.state.value.drafts.isEmpty() }
        compose.onNodeWithText("No drafts need account assignment.").assertExists()
    }

    @Test fun selectingEveryDraftOffersClearAllWithoutChangingData() {
        val source = DemoTransactions(emptyList())
        val drafts = drafts()
        val model = LedgerSettingsModel(ledger(source, drafts), DemoAllowList(), source)
        compose.setContent { NotiflyTheme { AccountReviewScreen(model) } }
        compose.waitUntil(5_000) { model.state.value.loaded }
        compose.onNodeWithText("Select all").performScrollTo().performClick()
        capture("review-drafts-selected-light")
        compose.onNodeWithContentDescription("Clear all").performClick()
        compose.onNodeWithContentDescription("2 selected").assertDoesNotExist()
        compose.onNodeWithText("Select all").assertExists()
        assertEquals(2, drafts.value.size)
    }

    private fun showDatedDrafts(preferences: AppPreferences, theme: ThemeMode, fontScale: Float): LedgerSettingsModel {
        val now = Clock.System.now()
        // A calendar day, because a day with a clock change is not 24 hours long.
        val yesterday = now.minus(1, DateTimeUnit.DAY, TimeZone.currentSystemDefault())
        val source = DemoTransactions(emptyList())
        val captures = DemoCaptures()
        fun log(age: kotlin.time.Duration, body: String?) = runBlocking { captures.record(RawCapture(sourceApp = "Gmail", capturedAt = now - age,
            body = body, result = CaptureResult.NEEDS_REVIEW, reason = "[TEST]")) }
        val rows = MutableStateFlow(listOf(
            CapturedDraft(1, log(24.days, "[TEST] Your order\n of PHP 168.00 has shipped"), "[TEST] Old payment", 16_800, TransactionType.EXPENSE, false, now - 24.days, "test.mail"),
            CapturedDraft(2, log(now - yesterday, "[TEST] Receipt for PHP 320.00 from a corner store, thank you for shopping with us today"), "Payment from Gmail", 32_000, TransactionType.EXPENSE, false, now - 400.days, "test.mail"),
            CapturedDraft(3, null, "[TEST] Today", 56_417, TransactionType.INCOME, true, now, "test.sms", accountHint = "4821")))
        val model = LedgerSettingsModel(ledger(source, rows), DemoAllowList(), source, preferences, captures = captures)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = theme) { Surface { AccountReviewScreen(model, mapOf("test.mail" to "Gmail", "test.sms" to "Messages")) } }
            }
        }
        compose.waitUntil(5_000) { model.state.value.loaded && model.state.value.captures.size == 2 }
        return model
    }

    @Test fun draftRowsShowDaySourceExcerptAndLogExpiryNewestFirst() {
        showDatedDrafts(prefs().also { runBlocking { it.setHideAmounts(false) } }, ThemeMode.LIGHT, 1f)
        compose.onNodeWithText("3 to review").assertExists()
        compose.onNodeWithText("Today").assertExists()
        compose.onNodeWithText("Yesterday").assertExists()
        // The receipt is dated 400 days ago but reached the queue yesterday, so it sorts by arrival and still shows its date.
        val dated = (Clock.System.now() - 400.days).toLocalDateTime(TimeZone.currentSystemDefault()).date
        compose.onNodeWithText("Dated ", substring = true).assertExists()
        compose.onNodeWithText(", ${dated.year}", substring = true).assertExists()
        compose.onNodeWithText("Messages · Income · Ending 4821", substring = true).assertExists()
        compose.onNodeWithText("Receipt for PHP 320.00", substring = true).assertExists()
        capture("review-drafts-dated-light")
        compose.onNodeWithText("[TEST] Your order of PHP 168.00 has shipped").performScrollTo().assertExists()
        compose.onNodeWithText("Original text removed in 6 days").assertExists()
        assertTrue(compose.onNodeWithContentDescription("[TEST] Today, ", substring = true).getUnclippedBoundsInRoot().top <
            compose.onNodeWithContentDescription("Payment from Gmail, ", substring = true).getUnclippedBoundsInRoot().top)
    }

    @Test fun hiddenAmountsAlsoHideNotificationExcerptsAtLargeText() {
        showDatedDrafts(prefs().also { runBlocking { it.setHideAmounts(true) } }, ThemeMode.DARK, 1.5f)
        compose.onAllNodesWithText("Amount hidden").onFirst().assertExists()
        compose.onNode(hasText("PHP", substring = true)).assertDoesNotExist()
        compose.onNode(hasContentDescription("PHP", substring = true)).assertDoesNotExist()
        capture("review-drafts-dated-dark-large")
    }

    @Test fun longAssignmentExplanationKeepsAccountPickerReachableAtLargeText() {
        val source = DemoTransactions(emptyList())
        val accounts = runBlocking { DemoLedger(source).observeAccounts().first() }
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme(themeMode = ThemeMode.DARK) {
                    ReviewAccountDialog(accounts, busy = false,
                        note = "[TEST] Review the selected drafts before confirming. ".repeat(30),
                        confirm = "Assign and confirm", dismiss = {}, apply = {})
                }
            }
        }
        compose.onNodeWithText("Choose an active account").performScrollTo().assertIsDisplayed()
        chooseAccount(accounts.first { !it.archived }.name)
        compose.onNodeWithText("Assign and confirm").assertIsEnabled()
        capture("review-account-dialog-dark-large", dialog = true)
    }

    @Test fun darkLargeTextDraftAssignmentExplicitlyConfirms() {
        val source = DemoTransactions(emptyList())
        val drafts = drafts()
        val model = LedgerSettingsModel(ledger(source, drafts), DemoAllowList(), source)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme(themeMode = ThemeMode.DARK) { Surface { AccountReviewScreen(model) } }
            }
        }
        compose.waitUntil(5_000) { model.state.value.loaded }
        compose.onNodeWithText("Select all").performScrollTo().performClick()
        capture("review-drafts-selected-dark-large")
        compose.onNodeWithContentDescription("Assign selected drafts").performClick()
        chooseAccount(model.state.value.accounts.first { !it.archived }.name)
        compose.onNodeWithText("Assign and confirm").performClick()
        compose.waitUntil(5_000) { model.state.value.drafts.isEmpty() }
        assertEquals(2, runBlocking { source.observeAll().first() }.size)
        assertTrue(runBlocking { source.observeAll().first() }.all { it.status == TransactionStatus.CONFIRMED })
    }

    @Test fun transferOnlyDraftSelectionCannotBeAssignedInBulk() {
        val source = DemoTransactions(emptyList())
        val drafts = drafts().also { it.value = listOf(it.value.first().copy(type = TransactionType.TRANSFER, toAccountId = 2)) }
        val model = LedgerSettingsModel(ledger(source, drafts), DemoAllowList(), source)
        compose.setContent { NotiflyTheme { AccountReviewScreen(model) } }
        compose.waitUntil(5_000) { model.state.value.loaded }
        compose.onNodeWithText("Select all").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Assign selected drafts").performClick()
        chooseAccount(model.state.value.accounts.first { !it.archived }.name)
        compose.onNodeWithText("Assign and confirm").assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, drafts.value.size)
        assertTrue(runBlocking { source.observeAll().first() }.isEmpty())
    }

    @Test fun billAssignmentStaysInReviewUntilExplicitConfirmation() {
        val source = DemoTransactions(emptyList())
        val bills = DemoBills()
        val now = Clock.System.now()
        val day = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        runBlocking {
            bills.observeBills().first().forEach { bills.delete(it.id) }
            (1..2).forEach { bills.save(Bill(name = "[TEST] Bill $it", amountMinor = 10_000,
                startsOn = day, repeat = BillRepeat.MONTHLY, status = TransactionStatus.NEEDS_REVIEW, createdAt = now)) }
        }
        val model = BillsModel(bills, source, DemoLedger(source, bills), prefs())
        compose.setContent { NotiflyTheme { BillReviewScreen(model) } }
        compose.waitUntil(5_000) { model.state.value.loaded && model.reviewAccounts.value.size > 1 }
        compose.onNodeWithText("Select all").performScrollTo().performClick()
        capture("review-bills-selected-light")
        compose.onNodeWithContentDescription("Assign account to bills").performClick()
        val account = model.reviewAccounts.value.first { it.id == 2L }
        chooseAccount(account.name)
        compose.onNodeWithText("Assign").performClick()
        compose.waitUntil(5_000) { model.state.value.bills.all { it.accountId == 2L } }
        assertTrue(model.state.value.bills.all { it.status == TransactionStatus.NEEDS_REVIEW })
        compose.onNodeWithText("Select all").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Confirm selected bills").performClick()
        compose.waitUntil(5_000) { model.state.value.detected.isEmpty() }
        assertTrue(runBlocking { bills.observePayments().first() }.isEmpty())
    }

    private val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    /** Two cycles back, so it never meets the demo card's own saved statement. */
    private fun statementDraft() = StatementDraft(id = 7, cardAccountId = 3, closingOn = null, closingBalanceMinor = null,
        minimumDueMinor = 62_403, dueOn = null, noticedOn = today.minus(70, DateTimeUnit.DAY), sourceApp = "[TEST] bank")
    private fun statementModel(statements: DemoCardStatements): BillsModel {
        val source = DemoTransactions(emptyList())
        val bills = DemoBills()
        runBlocking { bills.observeBills().first().forEach { bills.delete(it.id) } }
        return BillsModel(bills, source, DemoLedger(source, bills, statements = statements), prefs(), statements = statements)
    }
    private fun showStatementReview(model: BillsModel, theme: ThemeMode, fontScale: Float = 1f) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = theme) { Surface { BillReviewScreen(model) } }
            }
        }
        compose.waitUntil(5_000) { model.state.value.loaded && model.state.value.statementDrafts.isNotEmpty() && model.state.value.cards.isNotEmpty() }
    }

    @Test fun statementDraftAsksForItsMissingTotalBeforeItCounts() {
        val statements = DemoCardStatements(listOf(statementDraft()))
        val model = statementModel(statements)
        val before = runBlocking { statements.observeStatements().first() }
        showStatementReview(model, ThemeMode.LIGHT)
        compose.onNodeWithText("No bills need review.").assertDoesNotExist()
        capture("review-statement-draft-light")
        compose.onNodeWithText("Total not stated", substring = true).performClick()
        compose.onNodeWithText("Suggested from the card's statement day").assertExists()
        capture("review-statement-form-light", dialog = true)
        compose.onNodeWithText("Confirm").performClick()
        compose.onNodeWithText("Enter an amount with at most two decimal places.").assertExists()
        assertEquals(before, runBlocking { statements.observeStatements().first() })
        compose.onNodeWithText("Closing balance").performTextInput("12480.50")
        compose.onNodeWithText("Confirm").performClick()
        compose.waitUntil(5_000) { model.state.value.statementDrafts.isEmpty() }
        val saved = runBlocking { statements.observeStatements().first() }.single { it !in before }
        assertEquals(1_248_050L, saved.closingBalanceMinor)
        assertEquals(62_403L, saved.minimumDueMinor)
        assertTrue(saved.closingOn <= statementDraft().noticedOn)
        compose.onNodeWithText("Review statement").assertDoesNotExist()
        compose.onNodeWithText("No bills need review.").assertExists()
    }

    @Test fun statementDraftFormFitsLargeTextAndDismissSavesNothing() {
        val statements = DemoCardStatements(listOf(statementDraft().copy(closingBalanceMinor = 1_248_050)))
        val model = statementModel(statements)
        val before = runBlocking { statements.observeStatements().first() }
        showStatementReview(model, ThemeMode.DARK, fontScale = 1.5f)
        capture("review-statement-draft-dark-large")
        compose.onNodeWithText("From [TEST] bank", substring = true).performClick()
        capture("review-statement-form-dark-large", dialog = true)
        compose.onNodeWithText("Due date").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Dismiss draft").performClick()
        compose.waitUntil(5_000) { model.state.value.statementDrafts.isEmpty() }
        assertEquals(before, runBlocking { statements.observeStatements().first() })
    }

    @Test fun largeTextBillDialogKeepsPickerReachable() {
        val now = Clock.System.now()
        val source = DemoTransactions(listOf(Transaction(1, "[TEST] Short-window expense", 10_000,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
            occurredAt = now, sourceApp = null, captureId = null, accountId = 1)))
        val bills = DemoBills()
        val day = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        runBlocking { bills.save(Bill(name = "[TEST] Large-text match", amountMinor = 10_000,
            startsOn = day, repeat = BillRepeat.WEEKLY, status = TransactionStatus.CONFIRMED, createdAt = now)) }
        val model = TransactionsModel(source, withoutDrafts(source, bills), bills, initialFilters = TransactionFilters(needsReview = true))
        compose.setContent { NotiflyTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                TransactionsScreen(model)
            }
        } }
        compose.waitUntil(5_000) { model.state.value.rows.size == 1 && model.bulkBills.value.any { it.name == "[TEST] Large-text match" } }
        compose.onNode(hasContentDescription("[TEST] Short-window expense", substring = true) and
            hasContentDescription("Needs review", substring = true)).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("More transaction actions").performClick()
        compose.onNodeWithText("Assign bill").performClick()
        compose.onNodeWithText("Choose a bill").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("[TEST] Large-text match · ${dateWithYear(day)}").performClick()
        compose.onNodeWithText("Assign bill and confirm").assertIsEnabled()
    }

    @Test fun transactionAccountAssignmentAndSingleCompatibleBillLink() {
        val now = Clock.System.now()
        val source = DemoTransactions((1L..2L).map { Transaction(it, "[TEST] Expense $it", 10_000,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Other",
            occurredAt = now, sourceApp = null, captureId = null, accountId = 1) })
        val bills = DemoBills()
        val day = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
        val billId = runBlocking { bills.save(Bill(name = "[TEST] Match", amountMinor = 10_000,
            startsOn = day, repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = now)) }
        val model = TransactionsModel(source, withoutDrafts(source, bills), bills, initialFilters = TransactionFilters(needsReview = true))
        compose.setContent { NotiflyTheme { TransactionsScreen(model) } }
        compose.waitUntil(5_000) { model.state.value.rows.size == 2 && model.bulkAccounts.value.size > 1 }
        compose.onNode(hasContentDescription("[TEST] Expense 1", substring = true) and hasContentDescription("Needs review", substring = true)).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Select all").performClick()
        compose.onNodeWithContentDescription("More transaction actions").performClick()
        compose.onNodeWithText("Assign bill").performClick()
        compose.onNodeWithText("No unpaid bill matches this selection.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithContentDescription("More transaction actions").performClick()
        compose.onNodeWithText("Assign account").performClick()
        chooseAccount(model.bulkAccounts.value.first { it.id == 2L }.name)
        compose.onNodeWithText("Assign").performClick()
        compose.waitUntil(5_000) { runBlocking { source.observeAll().first() }.all { it.accountId == 2L } && !model.batchBusy.value }
        assertTrue(runBlocking { source.observeAll().first() }.all { it.status == TransactionStatus.NEEDS_REVIEW })
        compose.onNode(hasContentDescription("[TEST] Expense 1", substring = true) and hasContentDescription("Needs review", substring = true)).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("More transaction actions").performClick()
        compose.onNodeWithText("Assign bill").performClick()
        compose.onNodeWithText("Choose a bill").performClick()
        compose.onNodeWithText("[TEST] Match · ${dateWithYear(day)}").performClick()
        compose.onNodeWithText("Assign bill and confirm").performClick()
        compose.waitUntil(5_000) { runBlocking { source.byId(1) }?.status == TransactionStatus.CONFIRMED }
        assertEquals(1L, runBlocking { bills.observePayments().first().single { it.billId == billId } }.transactionId)
        assertEquals(TransactionStatus.NEEDS_REVIEW, runBlocking { source.byId(2) }!!.status)
    }
}
