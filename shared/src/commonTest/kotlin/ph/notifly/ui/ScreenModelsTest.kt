package ph.notifly.ui

import ph.notifly.data.catalog.StaticAppCatalog
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.plus
import kotlinx.datetime.minus
import kotlinx.datetime.atStartOfDayIn
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.AllowedApp
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.repository.FakeAllowListRepository
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenModelsTest {
    @Test fun draftAppCategoryPrefillsOnceAndManualCategorySurvivesReopening() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transactions = DemoTransactions()
            val ledger = DemoLedger(transactions)
            val categories = ledger.observeCategories().first()
            val food = categories.first { it.name == "Food" }
            val shopping = categories.first { it.name == "Shopping" }
            val apps = FakeAllowListRepository().apply {
                seed(AllowedApp("com.paymaya", "[TEST] Food", "Other", true, categoryId = food.id))
            }
            val draft = ledger.observeDrafts().first().single()
            ledger.observeAccounts().first().filter { draft.sourceApp in it.linkedApps }.forEach {
                ledger.saveAccount(it.copy(linkedApps = it.linkedApps - draft.sourceApp, primaryApps = it.primaryApps - draft.sourceApp))
            }
            apps.seed(AllowedApp(draft.sourceApp, "[TEST] Food", "Other", true, categoryId = food.id))
            val editor = EditorModel(transactions, 0, ledger = ledger, apps = apps, draftId = draft.id)
            runCurrent()
            assertEquals("Food", editor.state.value.category)
            editor.edit(category = "Shopping", accountId = 1)
            apps.setCategory(draft.sourceApp, food.id); runCurrent()
            assertEquals("Shopping", editor.state.value.category)
            editor.save(); runCurrent()
            val saved = transactions.observeAll().first().first { it.title == draft.title }
            assertEquals(shopping.id, saved.categoryId)
            val reopened = EditorModel(transactions, saved.id, ledger = ledger, apps = apps)
            runCurrent()
            assertEquals("Shopping", reopened.state.value.category)
            editor.viewModelScope.cancel(); reopened.viewModelScope.cancel()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun identifierSearchFindsValuesAndEditingPreservesThem() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val identifier = ph.notifly.domain.model.NotificationIdentifier(ph.notifly.domain.model.IdentifierType.ORDER, "AbC-000123")
            repository.upsert(repository.byId(2)!!.copy(identifiers = listOf(identifier)))
            val model = TransactionsModel(repository, DemoLedger(repository), computeDispatcher = StandardTestDispatcher(testScheduler))
            val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect {} }
            model.search("abc-000123")
            runCurrent()
            assertEquals(listOf(2L), model.state.value.rows.map { it.id })
            model.search("missing-reference")
            runCurrent()
            assertTrue(model.state.value.rows.isEmpty())
            val editor = EditorModel(repository, 2, ledger = DemoLedger(repository), apps = DemoAllowList())
            runCurrent()
            editor.edit(title = "[TEST] Edited identifier", accountId = 1)
            editor.save()
            runCurrent()
            assertEquals(listOf(identifier), repository.byId(2)?.identifiers)
            collect.cancelAndJoin()
            model.viewModelScope.cancel()
            editor.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun manualEntryFromLogDoesNotCopyRawTextIntoTransaction() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transactions = DemoTransactions()
            val captures = DemoCaptures()
            val editor = EditorModel(transactions, 0, captures, 3, ledger = DemoLedger(transactions), apps = DemoAllowList())
            runCurrent()
            assertNotNull(editor.state.value.sourceText)
            editor.edit(title = "Manual payment", amount = "25", accountId = 1)
            editor.save()
            runCurrent()
            val saved = transactions.observeAll().first().first { it.title == "Manual payment" }
            assertEquals("", saved.note)
            assertEquals("com.globe.gcash.android", saved.sourceApp)
            captures.redactBodies()
            assertTrue(captures.observeLog().first().all { it.body == null })
        } finally { Dispatchers.resetMain() }
    }
    @Test fun editingCapturedTransactionShowsLinkedRawText() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transactions = DemoTransactions()
            transactions.upsert(transactions.byId(2)!!.copy(captureId = 2))
            val editor = EditorModel(transactions, 2, DemoCaptures(), ledger = DemoLedger(transactions), apps = DemoAllowList())
            runCurrent()
            assertEquals("PHP 500.00 hold placed by SHELL.", editor.state.value.sourceText)
        } finally { Dispatchers.resetMain() }
    }
    @Test fun confirmedTransactionOpensReadOnlyAndEditingKeepsItConfirmed() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val id = 1L
            val editor = EditorModel(repository, id, ledger = DemoLedger(repository), apps = DemoAllowList())
            assertTrue(editor.state.value.viewing)
            runCurrent()
            assertTrue(editor.state.value.viewing)
            editor.startEditing()
            assertFalse(editor.state.value.viewing)
            editor.edit(title = "[TEST] Edited")
            editor.save()
            runCurrent()
            assertEquals(TransactionStatus.CONFIRMED, repository.byId(id)?.status)
            assertEquals("[TEST] Edited", repository.byId(id)?.title)
            val review = EditorModel(repository, 2, ledger = DemoLedger(repository), apps = DemoAllowList())
            runCurrent()
            assertFalse(review.state.value.viewing)
        } finally { Dispatchers.resetMain() }
    }
    @Test fun spokenListNamesTwoAppsThenCounts() {
        assertEquals("GCash", spokenList(listOf("GCash")))
        assertEquals("GCash and BPI", spokenList(listOf("GCash", "BPI")))
        assertEquals("GCash, BPI and 2 more", spokenList(listOf("GCash", "BPI", "Maya", "BDO")))
    }
    @Test fun reviewDoesNotMoveBalanceAndInvalidEditsDoNotWrite() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var model: EditorModel? = null
        try {
            val repository = DemoTransactions()
            assertEquals(4_800_000_000L, repository.observeConfirmedNetMinor().first())
            val editor = EditorModel(repository, 2, ledger = DemoLedger(repository), apps = DemoAllowList())
            model = editor
            runCurrent()
            editor.edit(title = "", amount = "0")
            editor.save()
            runCurrent()
            assertNotNull(editor.state.value.error)
            assertEquals(TransactionStatus.NEEDS_REVIEW, repository.byId(2)?.status)
            editor.edit(title = "Groceries", amount = "12.34")
            editor.edit(date = "2026-02-30")
            editor.save()
            assertNotNull(editor.state.value.error)
            editor.edit(date = "2026-09-20")
            editor.save()
            runCurrent()
            assertEquals(TransactionStatus.CONFIRMED, repository.byId(2)?.status)
            assertEquals(4_799_998_766L, repository.observeConfirmedNetMinor().first())
            repository.delete(2)
            assertEquals(4_800_000_000L, repository.observeConfirmedNetMinor().first())
        } finally { model?.viewModelScope?.cancel(); runCurrent(); Dispatchers.resetMain() }
    }
    @Test fun timePickerEditIsPreservedOnSave() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val editor = EditorModel(repository, 2, ledger = DemoLedger(repository), apps = DemoAllowList())
            runCurrent()
            editor.edit(time = "14:30")
            editor.save()
            runCurrent()
            val saved = repository.byId(2)!!
            val local = saved.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault())
            assertEquals(14, local.hour)
            assertEquals(30, local.minute)
        } finally { Dispatchers.resetMain() }
    }
    @Test fun dateEditResetsTimeButSameDateKeepsItAndTimeCanBeSetAfterward() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val original = kotlin.time.Instant.parse("2026-05-04T18:27:00Z")
            repository.upsert(repository.byId(2)!!.copy(occurredAt = original))
            val editor = EditorModel(repository, 2, ledger = DemoLedger(repository), apps = DemoAllowList())
            runCurrent()
            val loaded = editor.state.value
            val loadedLocal = original.toLocalDateTime(TimeZone.currentSystemDefault())
            assertEquals(loadedLocal.date.toString(), loaded.date)
            assertEquals("${loadedLocal.hour.toString().padStart(2, '0')}:${loadedLocal.minute.toString().padStart(2, '0')}", loaded.time)
            editor.edit(time = "15:42")
            editor.edit(date = editor.state.value.date)
            assertEquals("15:42", editor.state.value.time)
            editor.edit(date = loadedLocal.date.plus(1, kotlinx.datetime.DateTimeUnit.DAY).toString())
            assertEquals("00:00", editor.state.value.time)
            editor.edit(time = "09:18")
            assertEquals("09:18", editor.state.value.time)
        } finally { Dispatchers.resetMain() }
    }
    @Test fun newEntryRightAfterReconcileMovesTheBalance() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions(emptyList())
            val ledger = DemoLedger(repository)
            val wallet = ledger.observeAccounts().first().first { it.id == 1L }
            // A reconcile a moment ago; Windows' clock can hand two consecutive reads the same instant.
            ledger.saveAccount(wallet.copy(balanceMinor = 10_000, balanceAsOf = kotlin.time.Clock.System.now() - kotlin.time.Duration.parse("1ms")))
            val editor = EditorModel(repository, 0, ledger = ledger, apps = DemoAllowList(), computeDispatcher = StandardTestDispatcher(testScheduler))
            runCurrent()
            val now = kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            assertEquals(now.hour.toString().padStart(2, '0') + ":" + now.minute.toString().padStart(2, '0'), editor.state.value.time)
            editor.edit(title = "[TEST] Coffee", amount = "5", accountId = 1)
            assertFalse(editor.state.value.beforeBalanceDate)
            editor.save()
            runCurrent()
            val saved = repository.observeAll().first().first { it.title == "[TEST] Coffee" }
            val reconciled = ledger.observeAccounts().first().first { it.id == 1L }
            assertTrue(saved.occurredAt > reconciled.balanceAsOf)
            assertEquals(9_500L, accountBalances(listOf(reconciled), listOf(saved)).single().estimate)
            // Strict boundary: a row stamped exactly at the reconcile is excluded, one millisecond later counts.
            assertEquals(10_000L, accountBalances(listOf(reconciled), listOf(saved.copy(occurredAt = reconciled.balanceAsOf))).single().estimate)
            assertEquals(9_500L, accountBalances(listOf(reconciled),
                listOf(saved.copy(occurredAt = reconciled.balanceAsOf + kotlin.time.Duration.parse("1ms")))).single().estimate)
        } finally { Dispatchers.resetMain() }
    }
    @Test fun earlierEntryIsFlaggedAsBeforeTheBalanceDate() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions(emptyList())
            val ledger = DemoLedger(repository)
            val wallet = ledger.observeAccounts().first().first { it.id == 1L }
            ledger.saveAccount(wallet.copy(balanceMinor = 10_000, balanceAsOf = kotlin.time.Clock.System.now()))
            val editor = EditorModel(repository, 0, ledger = ledger, apps = DemoAllowList(), computeDispatcher = StandardTestDispatcher(testScheduler))
            runCurrent()
            editor.edit(accountId = 1, date = "2020-01-01")
            assertTrue(editor.state.value.beforeBalanceDate)
            editor.edit(accountId = 2)
            assertFalse(editor.state.value.beforeBalanceDate)
        } finally { Dispatchers.resetMain() }
    }
    @Test fun confirmSetsConfirmedAndUndoRestoresNeedsReview() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val model = TransactionsModel(repository, DemoLedger(repository), computeDispatcher = StandardTestDispatcher(testScheduler))
            val t = repository.byId(2)!!
            assertEquals(TransactionStatus.NEEDS_REVIEW, t.status)
            model.confirm(t)
            runCurrent()
            assertEquals(TransactionStatus.CONFIRMED, repository.byId(2)?.status)
            // confirm() emits UiEvent.Message(undo = t); re-upserting the pre-confirm transaction is the undo path.
            repository.upsert(t)
            assertEquals(TransactionStatus.NEEDS_REVIEW, repository.byId(2)?.status)
            model.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun deletingLinkedTransactionUndoRestoresItsBillPayment() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val transactions = DemoTransactions()
            val bills = DemoBills()
            val transaction = transactions.byId(2)!!.copy(title = "[TEST] linked payment", status = TransactionStatus.CONFIRMED)
            transactions.upsert(transaction)
            val bill = bills.observeBills().first().first()
            val due = bill.nextDue!!
            bills.settle(bill.id, due, transaction.id)
            val repository = object : ph.notifly.domain.repository.TransactionRepository by transactions {
                override suspend fun delete(id: Long) {
                    bills.observePayments().first().filter { it.transactionId == id }.forEach { bills.unsettle(it.id) }
                    transactions.delete(id)
                }
            }
            val model = TransactionsModel(repository, DemoLedger(transactions), bills, computeDispatcher = StandardTestDispatcher(testScheduler))
            val event = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { model.events.first() }

            model.delete(transaction)
            runCurrent()
            val message = assertIs<UiEvent.Message>(event.await())
            assertNull(repository.byId(transaction.id))
            assertTrue(bills.observePayments().first().isEmpty())

            message.undo?.let { repository.upsert(it) }
            message.onUndo?.invoke()

            assertEquals(transaction, repository.byId(transaction.id))
            assertEquals(transaction.id, bills.observePayments().first().single().transactionId)
            assertEquals(due, bills.observePayments().first().single().dueOn)
            model.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun bulkActionsConfirmPendingAndDeleteSelectedRows() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val model = TransactionsModel(repository, DemoLedger(repository), computeDispatcher = StandardTestDispatcher(testScheduler))
            val rows = repository.observeAll().first()
            model.confirmAll(rows)
            runCurrent()
            assertTrue(repository.observeAll().first().all { it.status == TransactionStatus.CONFIRMED })
            model.deleteAll(repository.observeAll().first())
            runCurrent()
            assertTrue(repository.observeAll().first().isEmpty())
            model.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun transferFilterShowsOnlyTransfers() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            repository.upsert(repository.byId(2)!!.copy(id = 0,
                type = ph.notifly.domain.model.TransactionType.TRANSFER, toAccountId = 2, status = TransactionStatus.NEEDS_REVIEW))
            val model = TransactionsModel(repository, DemoLedger(repository), computeDispatcher = StandardTestDispatcher(testScheduler))
            val states = mutableListOf<TransactionsState>()
            val job = launch { model.state.collect { states.add(it) } }
            runCurrent()
            model.filter(TransactionFilters(types = setOf(ph.notifly.domain.model.TransactionType.TRANSFER)))
            runCurrent()
            val rows = states.last().rows
            assertTrue(rows.isNotEmpty())
            assertTrue(rows.all { it.type == ph.notifly.domain.model.TransactionType.TRANSFER })
            job.cancelAndJoin()
            model.viewModelScope.cancel()
            advanceUntilIdle()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun reviewButtonOpensTheNeedsReviewFilter() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val model = TransactionsModel(repository, DemoLedger(repository), initialFilters = TransactionFilters(needsReview = true), computeDispatcher = StandardTestDispatcher(testScheduler))
            val states = mutableListOf<TransactionsState>()
            val job = launch { model.state.collect { states.add(it) } }
            runCurrent()
            assertTrue(states.last().filters.needsReview)
            assertTrue(states.last().rows.isNotEmpty())
            assertTrue(states.last().rows.all { it.status == TransactionStatus.NEEDS_REVIEW })
            job.cancelAndJoin()
            model.viewModelScope.cancel()
            advanceUntilIdle()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun hideRewardsFilterSurvivesANewTransactionsModel() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val store = object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
                private val state = kotlinx.coroutines.flow.MutableStateFlow(androidx.datastore.preferences.core.emptyPreferences())
                override val data = state
                override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                    transform(state.value).also { state.value = it }
            }
            val preferences = ph.notifly.data.local.AppPreferences(store)
            val repository = DemoTransactions()
            fun open() = TransactionsModel(repository, DemoLedger(repository), preferences = preferences,
                computeDispatcher = StandardTestDispatcher(testScheduler))
            val first = open()
            val collectFirst = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { first.state.collect {} }
            runCurrent()
            first.filter(first.state.value.filters.copy(hideRewards = true, needsReview = true))
            runCurrent()
            collectFirst.cancelAndJoin()
            first.viewModelScope.cancel()

            val reopened = open()
            val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { reopened.state.collect {} }
            runCurrent()
            assertTrue(reopened.state.value.filters.hideRewards)
            assertFalse(reopened.state.value.filters.needsReview, "only the rewards toggle persists")
            reopened.filter(TransactionFilters())
            runCurrent()
            assertFalse(preferences.hideRewards.first())
            collect.cancelAndJoin()
            reopened.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun budgetsLastMonthCountsOnlyConfirmedSpendingFromThePreviousMonth() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val zone = TimeZone.currentSystemDefault()
            val today = kotlin.time.Clock.System.now().toLocalDateTime(zone).date
            val first = kotlinx.datetime.LocalDate(today.year, today.month, 1)
            fun row(id: Long, minor: Long, on: kotlinx.datetime.LocalDate, status: TransactionStatus, currency: String = "PHP") = ph.notifly.domain.model.Transaction(id = id,
                title = "[TEST] spend", amountMinor = minor, currency = currency, type = TransactionType.EXPENSE, status = status, category = "Food",
                occurredAt = on.atStartOfDayIn(zone) + kotlin.time.Duration.parse("12h"), sourceApp = null, captureId = null, accountId = 1)
            val lastMonth = first.minus(10, kotlinx.datetime.DateTimeUnit.DAY)
            val transactions = DemoTransactions(listOf(row(1, 100_000, lastMonth, TransactionStatus.CONFIRMED),
                row(2, 30_000, lastMonth, TransactionStatus.NEEDS_REVIEW), row(3, 50_000, today, TransactionStatus.CONFIRMED),
                row(4, 7_000, lastMonth, TransactionStatus.CONFIRMED, "USD")))
            val model = BudgetsModel(DemoLedger(transactions), transactions = transactions, computeDispatcher = StandardTestDispatcher(testScheduler))
            val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.lastMonth.collect {} }
            runCurrent()
            assertEquals(LastMonthSpend(100_000, mapOf("Food" to 100_000L), first.minus(1, kotlinx.datetime.DateTimeUnit.MONTH),
                first.minus(1, kotlinx.datetime.DateTimeUnit.DAY)), model.lastMonth.value)
            collect.cancelAndJoin()
            model.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun searchMatchesAmountsAtEachRowsOwnCurrencyScale() {
        fun row(minor: Long, currency: String) = ph.notifly.domain.model.Transaction(title = "[TEST] row", amountMinor = minor, currency = currency,
            type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED, category = "Food", occurredAt = kotlin.time.Clock.System.now(),
            sourceApp = null, captureId = null, accountId = 1)
        val yen = row(1_500, "JPY")
        assertTrue(transactionSearch("1500", emptyMap())(yen))
        assertTrue(transactionSearch("1500", emptyMap())(row(1_500, "PHP")).not())
        assertTrue(transactionSearch("JPY 1,500", emptyMap())(yen))
        assertTrue(transactionSearch("1500", emptyMap())(row(1_500_00, "PHP")))
        assertTrue(transactionSearch("1500.00", emptyMap())(row(150_000, "USD")))
        assertTrue(transactionSearch("1500.50", emptyMap())(yen).not())
    }

    @Test fun hideRewardsFilterHidesOnlyInterestAndCashbackIncome() {
        val zone = kotlinx.datetime.TimeZone.of("Asia/Manila")
        fun row(type: TransactionType, category: String) = ph.notifly.domain.model.Transaction(title = "[TEST] reward", amountMinor = 100, type = type,
            status = TransactionStatus.CONFIRMED, category = category, occurredAt = kotlin.time.Instant.parse("2026-10-01T00:00:00Z"),
            sourceApp = null, captureId = null, accountId = 1)
        val hide = TransactionFilters(hideRewards = true)
        assertFalse(hide.matches(row(TransactionType.INCOME, "Interest"), zone))
        assertFalse(hide.matches(row(TransactionType.INCOME, "cashback"), zone))
        assertTrue(hide.matches(row(TransactionType.INCOME, "Salary"), zone))
        assertTrue(hide.matches(row(TransactionType.EXPENSE, "Interest"), zone), "only income is hidden")
        assertTrue(TransactionFilters().matches(row(TransactionType.INCOME, "Interest"), zone))
        val pending = row(TransactionType.INCOME, "Interest").copy(status = TransactionStatus.NEEDS_REVIEW)
        assertTrue(hide.copy(needsReview = true).matches(pending, zone), "review list keeps pending rewards")
    }

    @Test fun transactionFiltersCombineDimensions() {
        val zone = kotlinx.datetime.TimeZone.of("Asia/Manila")
        // 23:30 UTC on Oct 31 is already Nov 1 in Manila.
        val t = ph.notifly.domain.model.Transaction(title = "[TEST] filter", amountMinor = 100, type = ph.notifly.domain.model.TransactionType.TRANSFER,
            status = TransactionStatus.NEEDS_REVIEW, category = "Food", occurredAt = kotlin.time.Instant.parse("2026-10-31T23:30:00Z"),
            sourceApp = null, captureId = null, accountId = 1, toAccountId = 2)
        val oct = kotlinx.datetime.LocalDate(2026, 10, 1)..kotlinx.datetime.LocalDate(2026, 10, 31)
        val nov1 = kotlinx.datetime.LocalDate(2026, 11, 1)
        assertTrue(TransactionFilters(needsReview = true, types = setOf(ph.notifly.domain.model.TransactionType.TRANSFER)).matches(t, zone))
        assertFalse(TransactionFilters(needsReview = true, types = setOf(ph.notifly.domain.model.TransactionType.EXPENSE)).matches(t, zone))
        assertTrue(TransactionFilters(accountIds = setOf(2)).matches(t, zone), "matches the destination account")
        assertTrue(TransactionFilters(sourceApps = setOf(null, "com.example")).matches(t, zone), "null stands for manual")
        assertFalse(TransactionFilters(sourceApps = setOf("com.example")).matches(t, zone))
        assertFalse(TransactionFilters(categories = setOf("Food"), dates = oct).matches(t, zone))
        assertTrue(TransactionFilters(categories = setOf("Food", "Bills"), dates = nov1..nov1).matches(t, zone))
        assertEquals(2, TransactionFilters(needsReview = true, accountIds = setOf(1), dates = oct).searchCount)
        assertEquals(TransactionFilters(needsReview = true), TransactionFilters(needsReview = true, accountIds = setOf(1), dates = oct).clearSearch())
    }
    @Test fun accountCreatedFromTheEditorIsPicked() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions(emptyList())
            val ledger = DemoLedger(repository)
            val editor = EditorModel(repository, 0, ledger = ledger, apps = DemoAllowList(), computeDispatcher = StandardTestDispatcher(testScheduler))
            runCurrent()
            editor.edit(title = "[TEST] Coffee", amount = "5")
            editor.save()
            assertEquals("Choose an account.", editor.state.value.accountError)
            val id = ledger.saveAccount(Account(0, "[TEST] Wallet", AccountType.WALLET))
            runCurrent()
            assertEquals(id, editor.state.value.accountId)
            assertNull(editor.state.value.accountError)
            editor.viewModelScope.cancel()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun entryForAnAccountCreatedAfterOpeningTheEditorMovesItsBalance() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions(emptyList())
            val ledger = DemoLedger(repository)
            val editor = EditorModel(repository, 0, ledger = ledger, apps = DemoAllowList(), computeDispatcher = StandardTestDispatcher(testScheduler))
            runCurrent()
            val opened = editor.state.value.opened!!
            // The account form stamps a new account's balance date when it saves, after the editor opened.
            var asOf = kotlin.time.Clock.System.now()
            while (asOf <= opened) asOf = kotlin.time.Clock.System.now()
            val id = ledger.saveAccount(Account(0, "[TEST] Wallet", AccountType.WALLET, balanceMinor = 10_000, balanceAsOf = asOf))
            runCurrent()
            assertEquals(id, editor.state.value.accountId)
            while (kotlin.time.Clock.System.now() <= asOf) Unit
            assertFalse(editor.state.value.beforeBalanceDate)
            editor.edit(title = "[TEST] Coffee", amount = "5")
            editor.save()
            runCurrent()
            val saved = repository.observeAll().first().single()
            val account = ledger.observeAccounts().first().first { it.id == id }
            assertEquals(9_500L, accountBalances(listOf(account), listOf(saved)).single().estimate)
            editor.viewModelScope.cancel()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun allowListPinsListeningAppsAtTopAndKeepsOrderStableAfterToggle() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoAllowList()
            val model = AllowListModel(repository, StaticAppCatalog())
            val states = mutableListOf<AllowListState>()
            val job = launch { model.state.collect { states.add(it) } }
            runCurrent()
            val initial = states.last().apps.map { it.packageName }
            assertEquals(listOf("com.globe.gcash.android", "com.paymaya", "com.bpi.ng.app"), initial)
            model.toggle(repository.observeAll().first().first { it.packageName == "com.bpi.ng.app" })
            runCurrent()
            assertEquals(initial, states.last().apps.map { it.packageName })
            assertTrue(states.last().apps.first { it.packageName == "com.bpi.ng.app" }.listening)
            job.cancelAndJoin()
            model.viewModelScope.cancel()
            advanceUntilIdle()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun allowListSearchFiltersCaseInsensitively() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val model = AllowListModel(DemoAllowList(), StaticAppCatalog())
            val states = mutableListOf<AllowListState>()
            val job = launch { model.state.collect { states.add(it) } }
            runCurrent()
            model.search("may")
            advanceTimeBy(200)
            runCurrent()
            assertEquals(listOf("Maya"), states.last().apps.map { it.label })
            job.cancelAndJoin()
            model.viewModelScope.cancel()
            advanceUntilIdle()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun financeAllowListShowsOnlyListeningAppsAndTogglesFinance() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = FakeAllowListRepository()
            repository.seed(AllowedApp("com.maya", "Maya", "Wallet", listening = true), AllowedApp("com.game", "Game", "Other", listening = false))
            val model = AllowListModel(repository, StaticAppCatalog(), finance = true)
            val states = mutableListOf<AllowListState>()
            val job = launch { model.state.collect { states.add(it) } }
            runCurrent()
            assertEquals(listOf("com.maya"), states.last().apps.map { it.packageName })
            assertFalse(with(model) { states.last().apps.single().isChecked() })
            model.toggle(states.last().apps.single())
            runCurrent()
            val maya = repository.observeAll().first().first { it.packageName == "com.maya" }
            assertTrue(maya.finance)
            assertTrue(maya.listening)
            job.cancelAndJoin()
            model.viewModelScope.cancel()
            advanceUntilIdle()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun editorFlagsUnsavedChangesUntilRestored() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val editor = EditorModel(repository, 2, ledger = DemoLedger(repository), apps = DemoAllowList())
            runCurrent()
            val title = editor.state.value.title
            assertFalse(editor.state.value.dirty)
            editor.edit(title = "Changed")
            assertTrue(editor.state.value.dirty)
            editor.edit(title = title)
            assertFalse(editor.state.value.dirty)
            editor.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun transferTodoLinkSurvivesSaveReopenAndExpenseTypeChangesButNotIncome() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val ledger = DemoLedger(repository)
            val planner = DemoPlanner()
            val editor = EditorModel(repository, 0, ledger = ledger, apps = DemoAllowList(), planner = planner,
                computeDispatcher = StandardTestDispatcher(testScheduler))
            runCurrent()
            editor.edit(title = "[TEST] Card payment", amount = "100", type = TransactionType.TRANSFER,
                accountId = 1, toAccountId = 2, todoId = 3)
            editor.edit(fee = "0")
            assertEquals(3L, editor.state.value.todoId)
            editor.save()
            runCurrent()
            val saved = repository.observeAll().first().single { it.title == "[TEST] Card payment" }
            assertEquals(3L, saved.todoId)
            assertEquals(TransactionType.TRANSFER, saved.type)
            val reopened = EditorModel(repository, saved.id, ledger = ledger, apps = DemoAllowList(), planner = planner)
            runCurrent()
            reopened.edit(title = "[TEST] Renamed payment")
            assertEquals(3L, reopened.state.value.todoId)
            reopened.edit(type = TransactionType.EXPENSE)
            assertEquals(3L, reopened.state.value.todoId)
            reopened.edit(type = TransactionType.TRANSFER, toAccountId = 2)
            assertEquals(3L, reopened.state.value.todoId)
            reopened.edit(todoId = null)
            assertNull(reopened.state.value.todoId)
            reopened.edit(todoId = 3)
            reopened.edit(type = TransactionType.INCOME)
            assertNull(reopened.state.value.todoId)
            reopened.save()
            runCurrent()
            assertNull(repository.byId(saved.id)!!.todoId)
            editor.viewModelScope.cancel()
            reopened.viewModelScope.cancel()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun transferFeeIsRequiredForOriginsWithoutFreeTransfers() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            val ledger = DemoLedger(repository)
            val paid = ledger.saveAccount(Account(name = "Paid bank", type = AccountType.BANK))
            val free = ledger.saveAccount(Account(name = "Free bank", type = AccountType.BANK, freeTransfer = true))
            val editor = EditorModel(repository, 0, ledger = ledger, apps = DemoAllowList(), computeDispatcher = StandardTestDispatcher(testScheduler))
            runCurrent()
            editor.edit(type = TransactionType.TRANSFER, accountId = free, toAccountId = paid)
            assertFalse(editor.state.value.feeRequired)
            editor.edit(accountId = 1, toAccountId = paid)
            assertTrue(editor.state.value.feeRequired)
            editor.edit(title = "[TEST] fee", amount = "100", accountId = paid, toAccountId = free)
            editor.edit(fee = "15")
            assertTrue(editor.state.value.feeRequired)
            editor.save()
            runCurrent()
            val saved = repository.observeAll().first().first { it.title == "[TEST] fee" }
            assertEquals(1500L, saved.feeMinor)
            editor.viewModelScope.cancel()
            // Once the origin gains free transfers, the recorded fee survives an unrelated edit.
            ledger.saveAccount(ledger.observeAccounts().first().first { it.id == paid }.copy(freeTransfer = true))
            val reopened = EditorModel(repository, saved.id, ledger = ledger, apps = DemoAllowList())
            runCurrent()
            assertTrue(reopened.state.value.feeRequired)
            reopened.edit(title = "[TEST] fee renamed")
            reopened.save()
            runCurrent()
            assertEquals(1500L, repository.byId(saved.id)?.feeMinor)
            reopened.viewModelScope.cancel()
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }
    @Test fun searchAndFiltersReuseOptionsWhileLedgerAndLabelsRefreshThem() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val repository = DemoTransactions()
        val ledger = DemoLedger(repository)
        val model = TransactionsModel(repository, ledger, computeDispatcher = StandardTestDispatcher(testScheduler))
        val collector = backgroundScope.launch { model.state.collect {} }
        try {
            runCurrent()
            val initial = model.state.value
            assertTrue(initial.rows.isNotEmpty())
            model.search("no matching rows")
            runCurrent()
            assertTrue(model.state.value.rows.isEmpty())
            assertSame(initial.accountOptions, model.state.value.accountOptions)
            assertSame(initial.categoryOptions, model.state.value.categoryOptions)
            assertSame(initial.appOptions, model.state.value.appOptions)
            model.filter(TransactionFilters(types = setOf(TransactionType.INCOME)))
            runCurrent()
            assertSame(initial.accountOptions, model.state.value.accountOptions)
            assertSame(initial.categoryOptions, model.state.value.categoryOptions)
            assertSame(initial.appOptions, model.state.value.appOptions)

            val source = initial.rows.first { it.sourceApp != null }.sourceApp!!
            model.appLabels(mapOf(source to "[TEST] renamed app"))
            model.search("renamed app")
            model.filter(TransactionFilters())
            runCurrent()
            assertEquals(initial.rows.filter { it.sourceApp == source }, model.state.value.rows)
            assertNotSame(initial.appOptions, model.state.value.appOptions)

            repository.upsert(initial.rows.first().copy(id = 0, title = "[TEST] new category", category = "[TEST] category"))
            model.search("")
            runCurrent()
            assertTrue("[TEST] category" in model.state.value.categoryOptions)
            assertEquals(initial.rows.size + 1, model.state.value.rows.size)
            val account = ledger.observeAccounts().first().first()
            ledger.saveAccount(account.copy(name = "[TEST] renamed account"))
            runCurrent()
            assertEquals("[TEST] renamed account", model.state.value.accountNames[account.id])
        } finally {
            collector.cancel()
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun searchMatchesAccountNamesAndAppLabels() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            repository.upsert(repository.byId(2)!!.copy(id = 0, title = "[TEST] search", accountId = 2))
            val model = TransactionsModel(repository, DemoLedger(repository), computeDispatcher = StandardTestDispatcher(testScheduler))
            val states = mutableListOf<TransactionsState>()
            val job = launch { model.state.collect { states.add(it) } }
            runCurrent()
            model.search("maya wal")
            runCurrent()
            assertEquals(listOf("[TEST] search"), states.last().rows.map { it.title })
            model.search("zzz-no-match")
            runCurrent()
            assertTrue(states.last().rows.isEmpty())
            job.cancelAndJoin()
            model.viewModelScope.cancel()
            advanceUntilIdle()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun searchMatchesAmountsAsShown() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val repository = DemoTransactions()
            repository.upsert(repository.byId(2)!!.copy(id = 0, title = "[TEST] amount", amountMinor = 123456))
            val model = TransactionsModel(repository, DemoLedger(repository), computeDispatcher = StandardTestDispatcher(testScheduler))
            val states = mutableListOf<TransactionsState>()
            val job = launch { model.state.collect { states.add(it) } }
            runCurrent()
            for (query in listOf("1234", "1,234.56", "₱1,234.56", "−₱1,234.56", " 1234.56 ")) {
                model.search(query)
                runCurrent()
                assertEquals(listOf("[TEST] amount"), states.last().rows.map { it.title }, query)
            }
            for (query in listOf("1234.5", "12345", "123")) {
                model.search(query)
                runCurrent()
                assertTrue(states.last().rows.isEmpty(), query)
            }
            repository.upsert(repository.byId(2)!!.copy(id = 0, title = "[TEST] cents", amountMinor = 50))
            runCurrent()
            for (query in listOf("0", "00", "₱0")) {
                model.search(query)
                runCurrent()
                assertEquals(listOf("[TEST] cents"), states.last().rows.map { it.title }, query)
            }
            model.search("0.00")
            runCurrent()
            assertTrue(states.last().rows.isEmpty())
            job.cancelAndJoin()
            model.viewModelScope.cancel()
            advanceUntilIdle()
        } finally { Dispatchers.resetMain() }
    }
}
