package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.*
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.theme.*
import java.io.File

@RunWith(AndroidJUnit4::class)
class LedgerControlsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun categoryFiltersShowAndKeepTheSelectedType() {
        val model = LedgerSettingsModel(DemoLedger(DemoTransactions()), DemoAllowList())
        compose.setContent { NotiflyTheme { CategoriesScreen(model) } }
        compose.waitUntil { model.state.value.loaded }
        compose.onNodeWithText("Expense").assertIsSelected()
        compose.onNode(hasText("Income") and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)).performClick().assertIsSelected()
        compose.onNodeWithText("Expense").assertIsNotSelected()
        compose.onNode(hasText("Income") and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)).performClick().assertIsSelected()
    }

    @Test fun creditLimitValidatesSavesAndCanBeRemoved() {
        val ledger = DemoLedger(DemoTransactions())
        val id = runBlocking { ledger.saveAccount(Account(name = "Test credit card", type = AccountType.CARD)) }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        compose.setContent { NotiflyTheme { AccountEditorScreen(model, id) } }
        compose.waitUntil { model.state.value.loaded }
        val limit = compose.onNodeWithText("Credit limit (PHP, optional)")
        limit.performScrollTo().performTextInput("0")
        compose.onNodeWithText("Save account").performClick()
        compose.onNodeWithText("Enter a credit limit above zero with at most two decimal places.").performScrollTo().assertExists()
        limit.performTextReplacement("1.234")
        compose.onNodeWithText("Save account").performClick()
        compose.onNodeWithText("Enter a credit limit above zero with at most two decimal places.").performScrollTo().assertExists()
        limit.performTextReplacement("50000.50")
        compose.onNodeWithText("Save account").performClick()
        compose.waitUntil { runBlocking { ledger.observeAccounts().first().first { it.id == id }.creditLimitMinor == 5000050L } }
        limit.performScrollTo().performTextClearance()
        compose.onNodeWithText("Save account").performClick()
        compose.waitUntil { runBlocking { ledger.observeAccounts().first().first { it.id == id }.creditLimitMinor == null } }
    }

    @Test fun repeatedAccountSaveReturnsToTheSameInvalidName() {
        val model = LedgerSettingsModel(DemoLedger(DemoTransactions()), DemoAllowList())
        lateinit var focusManager: FocusManager
        compose.setContent {
            focusManager = LocalFocusManager.current
            NotiflyTheme { AccountEditorScreen(model, 3) }
        }
        compose.waitUntil { model.state.value.loaded }
        compose.onNodeWithText("Name").performTextReplacement("")
        compose.onNodeWithText("Save account").performClick()
        compose.onNodeWithText("Name").assertIsFocused()
        compose.runOnIdle { focusManager.clearFocus(force = true) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(8)
        compose.onNodeWithText("Save account").performClick()
        compose.onNodeWithText("Name").assertIsDisplayed().assertIsFocused()
    }

    @Test fun lateAccountValidationFocusesFieldBelowBannerInShortLargeTextForm() {
        val ledger = DemoLedger(DemoTransactions())
        val id = runBlocking { ledger.saveAccount(Account(name = "Test card", type = AccountType.CARD)) }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme { Surface(Modifier.requiredSize(360.dp, 360.dp)) { AccountEditorScreen(model, id) } }
            }
        }
        compose.waitUntil { model.state.value.loaded }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Monthly statement day (1–31, optional)"))
        compose.onNodeWithText("Monthly statement day (1–31, optional)").performTextInput("32")
        compose.onNodeWithText("Save account").performClick()
        compose.onNodeWithText("Monthly statement day (1–31, optional)").assertIsFocused()
    }

    @Test fun categoryEditorPreservesBudgetAndFeeMarkWhileEditingMetadata() {
        val ledger = DemoLedger(DemoTransactions())
        val original = runBlocking { ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name != "Other" } }
        runBlocking { ledger.saveCategory(original.copy(budgetMinor = 1_000, countsAsFees = true)) }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        lateinit var focusManager: FocusManager
        compose.setContent {
            focusManager = LocalFocusManager.current
            NotiflyTheme {
                CategoryEditorScreen(model, original.id, TransactionType.EXPENSE)
            }
        }
        compose.waitUntil { model.state.value.loaded }
        compose.onNodeWithText("Name").performTextReplacement("")
        compose.onNodeWithText("Save category").performClick()
        compose.onNodeWithText("Enter a category name.").assertExists()
        compose.onNodeWithText("Name").assertIsFocused()
        compose.runOnIdle { focusManager.clearFocus(force = true) }
        compose.onNodeWithText("Save category").performClick()
        compose.onNodeWithText("Name").assertIsFocused().performTextReplacement("Coffee")
        compose.onNodeWithText("Monthly budget (PHP, optional)").assertDoesNotExist()
        compose.onNodeWithText("Save category").assertIsDisplayed().performClick()
        compose.waitUntil { runBlocking { ledger.observeCategories().first().any { it.name == "Coffee" } } }
        val saved = runBlocking { ledger.observeCategories().first().first { it.id == original.id } }
        Assert.assertEquals(1_000L, saved.budgetMinor)
        Assert.assertTrue(saved.countsAsFees)
    }
    @Test fun categoryDeleteMovesTransactionsAndBillsInLightTheme() = categoryDeleteFlow(ThemeMode.LIGHT, 1f)
    @Test fun categoryDeleteMovesTransactionsAndBillsInDarkThemeAtLargeText() = categoryDeleteFlow(ThemeMode.DARK, 1.5f)
    private fun categoryDeleteFlow(themeMode: ThemeMode, fontScale: Float) {
        val transactions = DemoTransactions(emptyList())
        val bills = DemoBills(emptyList())
        val ledger = DemoLedger(transactions, bills)
        val sourceId = runBlocking { ledger.saveCategory(Category(name = "[TEST] Dining", type = TransactionType.EXPENSE)) }
        val destination = runBlocking { ledger.observeCategories().first().first { it.type == TransactionType.EXPENSE && it.name == "Food" } }
        val transactionId = runBlocking { transactions.upsert(Transaction(title = "[TEST] Dining purchase", amountMinor = 250,
            type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "[TEST] Dining", categoryId = sourceId,
            occurredAt = kotlin.time.Clock.System.now(), sourceApp = null, captureId = null, accountId = 1)) }
        runBlocking { bills.save(Bill(name = "[TEST] Dining bill", amountMinor = 300, category = "[TEST] Dining",
            accountId = 1, startsOn = kotlinx.datetime.LocalDate(2026, 10, 9), repeat = BillRepeat.ONCE,
            status = TransactionStatus.CONFIRMED, createdAt = kotlin.time.Clock.System.now())) }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        compose.setContent {
            NotiflyTheme(themeMode = themeMode) {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    CategoryEditorScreen(model, sourceId, TransactionType.EXPENSE)
                }
            }
        }
        compose.waitUntil { model.state.value.loaded }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Delete category"))
        compose.onNodeWithText("Delete category").performClick()
        compose.waitUntil { model.categoryDeletion.value?.usage != null }
        compose.onNodeWithText("1 transaction · 1 bill attached.").assertIsDisplayed()
        compose.onNodeWithText("Records will be moved to the selected category.", substring = true).assertExists()
        compose.onNodeWithText("Move and delete").assertExists()
        compose.onNodeWithText(destination.name).performScrollTo().performClick()
        compose.onNodeWithText("Move and delete").performScrollTo().performClick()
        compose.waitUntil { runBlocking { ledger.observeCategories().first().none { it.id == sourceId } } }
        Assert.assertEquals(destination.id, runBlocking { transactions.byId(transactionId)!!.categoryId })
        Assert.assertEquals(destination.name, runBlocking { bills.observeBills().first().single { it.name == "[TEST] Dining bill" }.category })
    }
    private fun screenshot(name: String) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
    }
    private fun screenshotPopup(name: String) {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let { bitmap ->
            File(context.getExternalFilesDir(null), name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    @Test fun linkedTransferDetailsShowTodoAndAccountFacts() = linkedTodoDetails(TransactionType.TRANSFER)
    @Test fun linkedExpenseDetailsKeepTodoFact() = linkedTodoDetails(TransactionType.EXPENSE)
    @Test fun incomeDetailsExcludeTodoFact() = linkedTodoDetails(TransactionType.INCOME)

    private fun linkedTodoDetails(type: TransactionType) {
        val transactions = DemoTransactions(emptyList())
        val ledger = DemoLedger(transactions)
        val planner = DemoPlanner()
        val id = runBlocking {
            planner.saveTodo(planner.todo(3)!!.copy(title = "[TEST] Linked mission"))
            transactions.upsert(Transaction(title = "[TEST] Saved payment", amountMinor = 50_000,
                type = type, status = TransactionStatus.CONFIRMED, category = "[TEST] Payment",
                occurredAt = kotlin.time.Clock.System.now(), sourceApp = null, captureId = null, accountId = 1,
                toAccountId = 2L.takeIf { type == TransactionType.TRANSFER },
                feeMinor = if (type == TransactionType.TRANSFER) 100 else 0, todoId = 3))
        }
        val editor = EditorModel(transactions, id, ledger = ledger, apps = DemoAllowList(), planner = planner)
        var dark by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (dark) 1.3f else 1f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { EditorScreen(editor, emptyMap()) }
                }
            }
        }
        compose.waitUntil { editor.state.value.loaded && editor.state.value.todos.isNotEmpty() }
        Assert.assertTrue(editor.state.value.viewing)
        for (darkTheme in listOf(false, true)) {
            compose.runOnIdle { dark = darkTheme }
            if (type == TransactionType.INCOME) {
                compose.onNodeWithText("Mission").assertDoesNotExist()
                compose.onNodeWithText("[TEST] Linked mission").assertDoesNotExist()
            } else {
                if (type == TransactionType.TRANSFER) {
                    for (label in listOf("From account", "To account", "Transfer fee")) {
                        compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
                    }
                } else compose.onNodeWithText("Account").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Mission").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("[TEST] Linked mission").assertIsDisplayed()
                screenshot("ledger-${type.name.lowercase()}-todo-details-${if (darkTheme) "dark-large" else "light"}.png")
            }
        }
    }

    @Test fun categoryTypesAccountsAndListeningAppsWorkInBothThemes() {
        val transactions = DemoTransactions()
        val ledger = DemoLedger(transactions)
        val apps = DemoAllowList()
        val editor = EditorModel(transactions, 0, ledger = ledger, apps = apps, planner = DemoPlanner())
        var dark by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (dark) 1.3f else 1f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { EditorScreen(editor, mapOf("com.globe.gcash.android" to "GCash", "com.paymaya" to "Maya")) }
                }
            }
        }
        compose.waitUntil { editor.state.value.accounts.isNotEmpty() }
        compose.runOnIdle { editor.edit(title = "Transfer", amount = "25", type = TransactionType.TRANSFER, accountId = 1, toAccountId = 2) }
        compose.onNodeWithText("From account").assertExists()
        compose.onNodeWithText("To account").performScrollTo().assertExists()
        compose.onNodeWithText("Mission").performScrollTo().performClick()
        compose.onNodeWithText("Log cash spending", substring = true).performScrollTo().performClick()
        compose.runOnIdle { Assert.assertEquals(3L, editor.state.value.todoId) }
        screenshot("ledger-transfer-light.png")
        compose.runOnIdle { dark = true }
        compose.onNodeWithText("Mission").performScrollTo().assertIsDisplayed()
        screenshot("ledger-transfer-dark-large.png")
        compose.runOnIdle { dark = true; editor.edit(type = TransactionType.INCOME) }
        compose.onNodeWithText("Mission").assertDoesNotExist()
        compose.onNodeWithText("Category").performScrollTo().performClick()
        compose.onNodeWithText("Salary").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { Assert.assertEquals("Salary", editor.state.value.category) }
        compose.onNodeWithText("Source details").performScrollTo().performClick()
        compose.onNodeWithText("Source app").performScrollTo().performClick()
        compose.onNodeWithText("GCash").assertExists()
        compose.onNodeWithText("Maya").performClick()
        compose.onNodeWithText("BPI Mobile").assertDoesNotExist()
        screenshot("ledger-income-dark-large.png")
        compose.runOnIdle { editor.edit(type = TransactionType.EXPENSE) }
        compose.runOnIdle { Assert.assertEquals("Other", editor.state.value.category) }
    }
    @Test fun accountsAndCategoryManagementRemainReadableAtLargeText() {
        val ledger = DemoLedger(DemoTransactions())
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        var categories by mutableStateOf(false)
        var dark by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        if (categories) CategoriesScreen(model) else AccountEditorScreen(model, 1)
                    }
                }
            }
        }
        compose.waitUntil { model.state.value.loaded }
        compose.onNodeWithText("Name").assertExists()
        screenshot("ledger-account-light-large.png")
        compose.onNodeWithText("Save account").assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle { categories = true; dark = true }
        compose.onNodeWithText("Food").assertExists()
        screenshot("ledger-categories-dark-large.png")
        compose.onNodeWithText("Income").performClick()
        compose.onNodeWithText("Salary").assertExists()
        compose.onNodeWithText("Food").assertDoesNotExist()
        Assert.assertEquals(2, runBlocking { ledger.observeCategories().first().count { it.name == "Other" } })
    }

    @Test fun searchableEditorChoicesCommitOnlyOnSelection() {
        val transactions = DemoTransactions()
        val editor = EditorModel(transactions, 0, ledger = DemoLedger(transactions), apps = DemoAllowList())
        compose.setContent {
            NotiflyTheme {
                Surface(Modifier.fillMaxSize()) {
                    EditorScreen(editor, mapOf("com.globe.gcash.android" to "GCash"))
                }
            }
        }
        compose.waitUntil { editor.state.value.accounts.isNotEmpty() }

        fun open(title: String) {
            if (title == "Source app" && compose.onAllNodesWithText("Source app").fetchSemanticsNodes().isEmpty())
                compose.onNodeWithText("Source details").performScrollTo().performClick()
            compose.onNodeWithText(title).performScrollTo().performClick() }
        fun type(query: String) { compose.onNode(isFocused()).performTextInput(query) }
        fun unchanged(account: Long?, destination: Long?, category: String, source: String?) {
            compose.runOnIdle {
                Assert.assertEquals(account, editor.state.value.accountId)
                Assert.assertEquals(destination, editor.state.value.toAccountId)
                Assert.assertEquals(category, editor.state.value.category)
                Assert.assertEquals(source, editor.state.value.sourceApp)
            }
        }

        compose.runOnIdle { editor.edit(title = "Search", amount = "25", accountId = 1, sourceApp = "com.paymaya") }
        open("Account")
        type("  WALLET  ")
        compose.onNodeWithText("GCash wallet").assertExists()
        unchanged(1, null, editor.state.value.category, "com.paymaya")
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("Maya wallet").assertExists()
        compose.onNode(isFocused()).performImeAction()
        Assert.assertEquals(2, transactions.observeAll().value.size)
        open("Account")
        compose.onAllNodesWithText("GCash wallet").assertCountEquals(2)
        compose.onNodeWithText("Maya wallet").assertExists()
        compose.onNodeWithText("Maya wallet").performClick()
        unchanged(2, null, editor.state.value.category, "com.paymaya")

        compose.runOnIdle { editor.edit(type = TransactionType.TRANSFER, accountId = 1, toAccountId = null) }
        open("From account")
        type("  maYa ")
        compose.onNodeWithText("Maya wallet").assertExists()
        unchanged(1, null, "Transfer", "com.paymaya")
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("GCash wallet").assertExists()
        type("  maYa ")
        compose.onNodeWithText("Maya wallet").performClick()
        unchanged(2, null, "Transfer", "com.paymaya")

        open("To account")
        type("MAYA")
        compose.onNodeWithText("No matching accounts").assertExists()
        unchanged(2, null, "Transfer", "com.paymaya")
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("GCash wallet").assertExists()
        compose.onNodeWithText("GCash wallet").performClick()
        unchanged(2, 1, "Transfer", "com.paymaya")

        compose.runOnIdle { editor.edit(type = TransactionType.INCOME) }
        open("Category")
        type("  sAL ")
        compose.onNodeWithText("Salary").assertExists()
        compose.onNodeWithText("Food").assertDoesNotExist()
        unchanged(2, null, "Other", "com.paymaya")
        compose.onNodeWithContentDescription("Clear search").performClick()
        compose.onNodeWithText("Other").assertExists()
        type("Salary")
        compose.onAllNodesWithText("Salary").get(1).performClick()
        unchanged(2, null, "Salary", "com.paymaya")

        compose.runOnIdle { editor.edit(type = TransactionType.EXPENSE) }
        open("Category")
        type("salary")
        compose.onNodeWithText("No matching categories").assertExists()
        unchanged(2, null, "Other", "com.paymaya")
        compose.onNode(isFocused()).performImeAction()

        compose.onNodeWithText("Source details").performScrollTo().performClick()
        open("Source app")
        type("zz-no-source")
        compose.onNodeWithText("No matching sources").assertExists()
        unchanged(2, null, "Other", "com.paymaya")
        compose.onNodeWithContentDescription("Clear search").performClick()
        type("com.pay")
        compose.onNodeWithText("com.paymaya").assertExists()
        unchanged(2, null, "Other", "com.paymaya")
        compose.onNodeWithText("com.paymaya").performClick()
        open("Source app")
        type("MAN")
        compose.onNodeWithText("Manual").assertExists()
        unchanged(2, null, "Other", "com.paymaya")
        compose.onNodeWithText("Manual").performClick()
        unchanged(2, null, "Other", null)
    }

    @Test fun capturedTransactionSourceStaysAvailableInPicker() {
        val transactions = DemoTransactions(listOf(Transaction(
            id = 1, title = "Captured", amountMinor = 500, type = TransactionType.EXPENSE,
            status = TransactionStatus.NEEDS_REVIEW, category = "Shopping", occurredAt = kotlin.time.Clock.System.now(),
            sourceApp = "com.paymaya", captureId = 55, accountId = 1,
        )))
        val editor = EditorModel(transactions, 1, ledger = DemoLedger(transactions), apps = DemoAllowList())
        compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) { EditorScreen(editor) } } }
        compose.waitUntil { editor.state.value.accounts.isNotEmpty() }
        compose.onNodeWithText("Source details").performScrollTo().performClick()
        compose.onNodeWithText("Source: com.paymaya").performScrollTo().assertExists()
        compose.onNodeWithText("Source app").assertDoesNotExist()
        Assert.assertEquals("com.paymaya", editor.state.value.sourceApp)
    }

    @Test fun allSearchableFieldsDiscardQueriesOnDismissDoneAndFocusLoss() {
        val transactions = DemoTransactions()
        val editor = EditorModel(transactions, 0, ledger = DemoLedger(transactions), apps = DemoAllowList())
        lateinit var focusManager: FocusManager
        compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) {
            focusManager = LocalFocusManager.current
            EditorScreen(editor, mapOf("com.globe.gcash.android" to "GCash"))
        } } }
        compose.waitUntil { editor.state.value.accounts.isNotEmpty() }
        // title, selected label, partial query, matching option, nonmatching option, empty-result noun
        val fields = listOf(
            listOf("Account", "Maya wallet", "  gCa ", "GCash wallet", "Maya wallet", "accounts"),
            listOf("Category", "Other", "  sAL ", "Salary", "Income", "categories"),
            listOf("Source app", "com.paymaya", "  gCa ", "GCash", "Manual", "sources"),
            listOf("From account", "Maya wallet", "  gCa ", "GCash wallet", "Maya wallet", "accounts"),
            listOf("To account", "GCash wallet", "  gCa ", "GCash wallet", "Maya wallet", "accounts"),
        )
        for (field in fields) {
            val (title, selected, query, match, excluded) = field
            val noun = field[5]
            compose.runOnIdle { editor.edit(title = "Search dismissal", amount = "25",
                type = if (title.endsWith("account")) TransactionType.TRANSFER else TransactionType.INCOME,
                accountId = 2, toAccountId = 1, category = "Other", sourceApp = "com.paymaya") }
            val before = editor.state.value
            fun open() {
                if (title == "Source app" && compose.onAllNodesWithText(title).fetchSemanticsNodes().isEmpty())
                    compose.onNodeWithText("Source details").performScrollTo().performClick()
                compose.onNodeWithText(title).performScrollTo().performClick()
            }
            fun unchanged() { compose.runOnIdle { Assert.assertEquals(before, editor.state.value) } }
            open()
            compose.onNode(isFocused()).performTextInput("zz-no-match")
            compose.onNodeWithText("No matching $noun").assertExists()
            unchanged()
            if (title == "Source app") screenshotPopup("search-source-no-matches.png")
            compose.onNodeWithContentDescription("Clear search").performClick()
            compose.onNode(hasText(match).and(hasAnyAncestor(isPopup()))).assertExists()
            unchanged()
            compose.onNode(isFocused()).performTextInput(query)
            compose.onNode(hasText(match).and(hasAnyAncestor(isPopup()))).assertExists()
            compose.onNode(hasText(excluded).and(hasAnyAncestor(isPopup()))).assertDoesNotExist()
            // Selecting the query text must not reset the filter to the entire option list.
            compose.onNode(isFocused()).performTextInputSelection(TextRange(0, query.length))
            compose.onNode(hasText(excluded).and(hasAnyAncestor(isPopup()))).assertDoesNotExist()
            unchanged()
            if (title == "Source app") screenshotPopup("search-source-filtered.png")
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitForIdle()
            // Android can consume the first Back to hide the IME before dismissing the menu.
            if (compose.onAllNodes(isPopup()).fetchSemanticsNodes().isNotEmpty())
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                    .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.onNode(isPopup()).assertDoesNotExist()
            compose.onNodeWithText(selected).assertExists()
            unchanged()
            open()
            compose.onNode(hasText(match).and(hasAnyAncestor(isPopup()))).assertExists()
            compose.onNode(isFocused()).performTextInput("uncommitted")
            compose.onNode(isFocused()).performImeAction()
            compose.onNode(isPopup()).assertDoesNotExist()
            compose.onNodeWithText(selected).assertExists()
            unchanged()
            open()
            compose.onNode(isFocused()).performTextInput("uncommitted")
            compose.runOnIdle { focusManager.clearFocus() }
            compose.onNode(isPopup()).assertDoesNotExist()
            compose.onNodeWithText(selected).assertExists()
            unchanged()
        }
        Assert.assertEquals(2, transactions.observeAll().value.size)
    }

    @Test fun emptyChoicesExplainAvailabilityAndKeepCreateAccountAction() {
        val transactions = DemoTransactions()
        val baseLedger = DemoLedger(transactions)
        val ledger = object : LedgerRepository by baseLedger {
            override fun observeAccounts() = kotlinx.coroutines.flow.flowOf(emptyList<Account>())
        }
        val editor = EditorModel(transactions, 0, ledger = ledger, apps = DemoAllowList())
        var emptyCategories by mutableStateOf(false)
        compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) {
            if (emptyCategories) ChoiceField("Category", "", emptyList<String>(), searchable = true,
                emptyLabel = "categories", label = { it }, choose = { Assert.fail("Empty list cannot select") })
            else EditorScreen(editor)
        } } }
        compose.waitUntil { editor.state.value.ready }
        compose.onNodeWithText("Account").performScrollTo().performClick()
        compose.onNodeWithText("No accounts available").assertExists()
        compose.onNode(isFocused()).performTextInput("missing")
        compose.onNodeWithText("No accounts available").assertExists()
        compose.onNode(isFocused()).performImeAction()
        compose.onNodeWithText("Create an account").assertExists()
        compose.runOnIdle { emptyCategories = true }
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("No categories available").assertExists()
    }

    @Test fun editingRetainsCurrentArchivedChoicesAndExcludesOtherArchivedChoices() {
        val transactions = DemoTransactions(listOf(Transaction(id = 1, title = "Existing transfer",
            amountMinor = 500, type = TransactionType.TRANSFER, status = TransactionStatus.CONFIRMED,
            category = "Transfer", occurredAt = kotlin.time.Clock.System.now(), sourceApp = null, captureId = null,
            accountId = 1, toAccountId = 2)))
        val baseLedger = DemoLedger(transactions)
        val accounts = listOf(Account(1, "Archived from", AccountType.WALLET, archived = true),
            Account(2, "Archived destination", AccountType.WALLET, archived = true),
            Account(3, "Other archived", AccountType.WALLET, archived = true),
            Account(4, "Active wallet", AccountType.WALLET))
        val categories = listOf(Category(1, "Retained category", TransactionType.EXPENSE, archived = true),
            Category(2, "Hidden category", TransactionType.EXPENSE, archived = true),
            Category(3, "Income only", TransactionType.INCOME))
        val ledger = object : LedgerRepository by baseLedger {
            override fun observeAccounts() = kotlinx.coroutines.flow.flowOf(accounts)
            override fun observeCategories() = kotlinx.coroutines.flow.flowOf(categories)
        }
        val editor = EditorModel(transactions, 1, ledger = ledger, apps = DemoAllowList())
        compose.setContent { NotiflyTheme { Surface(Modifier.fillMaxSize()) { EditorScreen(editor) } } }
        compose.waitUntil { editor.state.value.accounts.size == 4 }
        compose.runOnIdle { editor.startEditing() }
        compose.onNodeWithText("From account").performScrollTo().performClick()
        compose.onAllNodesWithText("Archived from").assertCountEquals(2)
        compose.onNode(hasText("Archived destination").and(hasAnyAncestor(isPopup()))).assertDoesNotExist()
        compose.onNode(hasText("Other archived").and(hasAnyAncestor(isPopup()))).assertDoesNotExist()
        compose.onNode(isFocused()).performImeAction()
        compose.onNodeWithText("To account").performScrollTo().performClick()
        compose.onAllNodesWithText("Archived destination").assertCountEquals(2)
        compose.onNode(hasText("Archived from").and(hasAnyAncestor(isPopup()))).assertDoesNotExist()
        compose.onNode(hasText("Other archived").and(hasAnyAncestor(isPopup()))).assertDoesNotExist()
        compose.onNode(isFocused()).performImeAction()
        // A retained legacy category remains searchable even when it is absent from eligible categories.
        compose.runOnIdle { editor.edit(type = TransactionType.EXPENSE, category = "Retained category") }
        compose.onNodeWithText("Category").performScrollTo().performClick()
        compose.onNode(isFocused()).performTextInput("  ReTAIN ")
        compose.onNodeWithText("Retained category").assertExists()
        compose.onNodeWithText("Hidden category").assertDoesNotExist()
        compose.onNodeWithText("Income only").assertDoesNotExist()
        compose.onNodeWithText("Retained category").performClick()
        Assert.assertEquals("Retained category", editor.state.value.category)
    }

    @Test fun searchableLongAccountMenuScrollsAtLargeTextInBothThemes() {
        val transactions = DemoTransactions()
        val accounts = (1..24).map { Account(it.toLong(), "Account $it · ${"Bank and savings wallet ".repeat(2)}", AccountType.WALLET) }
        val baseLedger = DemoLedger(transactions)
        val ledger = object : LedgerRepository by baseLedger {
            override fun observeAccounts() = kotlinx.coroutines.flow.flowOf(accounts)
        }
        val editor = EditorModel(transactions, 0, ledger = ledger, apps = DemoAllowList())
        var dark by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        EditorScreen(editor)
                    }
                }
            }
        }
        compose.waitUntil { editor.state.value.accounts.size == accounts.size }
        compose.runOnIdle { editor.edit(title = "Long account search", amount = "25", accountId = 1) }
        compose.onNodeWithText("Account").performScrollTo().performClick()
        compose.onNode(isPopup().and(hasAnyDescendant(hasScrollAction()))).assertExists()
        compose.waitForIdle()
        screenshotPopup("search-menu-light-large.png")
        compose.runOnIdle { dark = true }
        compose.waitForIdle()
        screenshotPopup("search-menu-dark-large.png")
        val longName = accounts.last().name
        compose.onNode(isFocused()).performTextInput("Account 24")
        compose.onNodeWithText(longName).assertExists().performClick()
        compose.runOnIdle { Assert.assertEquals(24L, editor.state.value.accountId) }
    }

    @Test fun accountAssignmentKeepsReviewAndDiscardSeparateAtLargeText() {
        val transactions = DemoTransactions()
        val baseLedger = DemoLedger(transactions)
        val original = runBlocking { baseLedger.observeDrafts().first().single() }
        val title = "[TEST] Purchase awaiting account assignment with a long merchant name"
        val drafts = kotlinx.coroutines.flow.MutableStateFlow(listOf(original.copy(title = title), original.copy(id = 2, title = "[TEST] Keep this draft")))
        val ledger = object : LedgerRepository by baseLedger {
            override fun observeDrafts() = drafts
            override suspend fun deleteDraft(id: Long) { drafts.value = drafts.value.filterNot { it.id == id } }
        }
        val model = LedgerSettingsModel(ledger, DemoAllowList())
        var route by mutableStateOf<String?>(null)
        var dark by mutableStateOf(false)
        compose.setContent {
            LaunchedEffect(model) { model.events.collect { if (it is UiEvent.Navigate) route = it.route } }
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { AccountReviewScreen(model) }
                }
            }
        }
        compose.waitUntil { model.state.value.loaded }
        compose.onNodeWithText(title).performScrollTo().performClick()
        compose.waitUntil { route == "draft/${original.id}" }
        screenshot("assign-accounts-light-large.png")
        compose.runOnIdle { dark = true }
        screenshot("assign-accounts-dark-large.png")
        compose.runOnIdle { route = null }
        compose.onNodeWithContentDescription("Discard $title").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performScrollTo().performClick()
        compose.onNodeWithText("Discard draft?").assertIsDisplayed()
        compose.onNode(hasText(title) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { Assert.assertNull(route) }
        Assert.assertEquals(2, drafts.value.size)
        compose.onNodeWithContentDescription("Discard $title").performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.waitUntil { drafts.value.size == 1 }
        Assert.assertEquals(2L, drafts.value.single().id)
        compose.onNodeWithContentDescription("Discard [TEST] Keep this draft").performScrollTo().performClick()
        compose.onNodeWithText("Discard").performClick()
        compose.onNodeWithText("No drafts need account assignment.").assertIsDisplayed()
        Assert.assertEquals(2, runBlocking { transactions.observeAll().first().size })
    }
}
