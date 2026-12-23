package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours

@RunWith(RobolectricTestRunner::class)
class LedgerPersistenceTest {
    private fun database() = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build()
    private fun transaction(account: Long = 1, type: TransactionType = TransactionType.EXPENSE, to: Long? = null) =
        Transaction(title = "Test transaction", amountMinor = 100, type = type,
            status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = Clock.System.now(),
            sourceApp = null, captureId = null, accountId = account, toAccountId = to)

    @Test fun creditLimitRoundTripsAndBalanceReconciliationPreservesIt() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val id = dao.saveAccount(Account(name = "Credit card", type = AccountType.CARD, creditLimitMinor = 5000000))
            val saved = dao.accountById(id)!!.toDomain(emptyList())
            assertEquals(5000000L, saved.creditLimitMinor)
            dao.saveAccount(saved.copy(balanceMinor = 1750000))
            assertEquals(5000000L, dao.accountById(id)!!.creditLimitMinor)
            dao.saveAccount(saved.copy(creditLimitMinor = null))
            assertNull(dao.accountById(id)!!.creditLimitMinor)
        } finally { db.close() }
    }

    @Test fun lockedFundsFlagRoundTripsAndDefaultsToCounted() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val id = dao.saveAccount(Account(name = "Savings", type = AccountType.BANK))
            val saved = dao.accountById(id)!!.toDomain(emptyList())
            assertFalse(saved.excludedFromBalance)
            dao.saveAccount(saved.copy(excludedFromBalance = true))
            assertTrue(dao.accountById(id)!!.toDomain(emptyList()).excludedFromBalance)
            // Reconciling a balance must not silently put the account back into the headline.
            dao.saveAccount(dao.accountById(id)!!.toDomain(emptyList()).copy(balanceMinor = 100))
            assertTrue(dao.accountById(id)!!.toDomain(emptyList()).excludedFromBalance)
            assertFailsWith<IllegalArgumentException> {
                dao.saveAccount(Account(name = "Card", type = AccountType.CARD, excludedFromBalance = true))
            }
        } finally { db.close() }
    }

    @Test fun validatesReferencesAndRenamesWithoutLosingBudgetsOrHistory() = runTest {
        val db = database()
        try {
            db.seedTestAccounts()
            val dao = db.ledgerDao()
            val repository = TransactionRepositoryImpl(db.transactionDao())
            assertFailsWith<IllegalArgumentException> { repository.upsert(transaction(999)) }
            assertFailsWith<IllegalArgumentException> { repository.upsert(transaction().copy(categoryId = 999)) }
            assertFailsWith<IllegalArgumentException> { repository.upsert(transaction(type = TransactionType.TRANSFER)) }
            assertFailsWith<IllegalArgumentException> { repository.upsert(transaction(type = TransactionType.TRANSFER, to = 1)) }
            val id = repository.upsert(transaction())
            val category = dao.categoryById(repository.byId(id)!!.categoryId!!)!!
            dao.saveCategory(category.toDomain().copy(budgetMinor = 5000))
            // Other is protected; custom categories can be renamed or archived.
            val customId = dao.saveCategory(Category(name = "Coffee", type = TransactionType.EXPENSE, budgetMinor = 500))
            val coffeeId = repository.upsert(transaction().copy(category = "Coffee", categoryId = customId))
            dao.saveCategory(dao.categoryById(customId)!!.toDomain().copy(name = "Cafes"))
            assertEquals("Cafes", repository.byId(coffeeId)!!.category)
            assertEquals(customId, repository.byId(coffeeId)!!.categoryId)
            assertEquals(500L, dao.categoryById(customId)!!.budgetMinor)
            assertTrue(dao.pendingChanges().any { it.transactionId == coffeeId })
            dao.saveCategory(dao.categoryById(customId)!!.toDomain().copy(archived = true))
            assertFailsWith<IllegalArgumentException> { repository.upsert(transaction().copy(categoryId = customId)) }
            repository.upsert(repository.byId(coffeeId)!!.copy(amountMinor = 200))
            assertFailsWith<IllegalArgumentException> { dao.saveAccount(Account(1, "Maya", AccountType.CARD)) }
            assertFailsWith<IllegalArgumentException> { dao.deleteAccount(1) }
            dao.saveAccount(dao.accountById(1)!!.toDomain(dao.links()).copy(archived = true))
            assertFailsWith<IllegalArgumentException> { repository.upsert(transaction()) }
            assertEquals(id, repository.upsert(repository.byId(id)!!.copy(amountMinor = 300)))
        } finally { db.close() }
    }

    @Test fun categoryNamesAreTrimmedUniqueWithinTypeIncludingArchived() = runTest {
        val db = database()
        try {
            db.seedTestAccounts()
            val dao = db.ledgerDao()
            val id = dao.saveCategory(Category(name = "  Dining  ", type = TransactionType.EXPENSE, archived = true))
            assertEquals("Dining", dao.categoryById(id)!!.name)
            dao.saveCategory(dao.categoryById(id)!!.toDomain())
            assertFailsWith<IllegalArgumentException> { dao.saveCategory(Category(name = " dining ", type = TransactionType.EXPENSE)) }
            assertFailsWith<IllegalArgumentException> { dao.saveCategory(dao.categoryById(id)!!.toDomain().copy(name = "OTHER")) }
            assertTrue(dao.saveCategory(Category(name = "Dining", type = TransactionType.INCOME)) > 0)
        } finally { db.close() }
    }

    @Test fun subCategoriesFollowParentRulesAndArePromotedWhenTheParentIsDeleted() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val food = dao.saveCategory(Category(name = "Food", type = TransactionType.EXPENSE, budgetMinor = 1000))
            val income = dao.saveCategory(Category(name = "Gigs", type = TransactionType.INCOME))
            val groceries = dao.saveCategory(Category(name = "Groceries", type = TransactionType.EXPENSE, budgetMinor = 500, parentId = food))
            assertEquals(food, dao.categoryById(groceries)!!.parentId)
            assertNull(dao.categoryById(groceries)!!.budgetMinor)
            assertEquals(1000L, dao.categoryById(food)!!.budgetMinor)
            assertFailsWith<IllegalArgumentException> { dao.saveCategory(Category(name = "Cafe", type = TransactionType.EXPENSE, parentId = groceries)) }
            assertFailsWith<IllegalArgumentException> { dao.saveCategory(Category(name = "Tips", type = TransactionType.EXPENSE, parentId = income)) }
            assertFailsWith<IllegalArgumentException> { dao.saveCategory(dao.categoryById(food)!!.toDomain().copy(parentId = food)) }
            // Subs spend against the parent, so they take no budget of their own or group membership.
            assertFailsWith<IllegalArgumentException> { dao.saveBudgetPlan(FinancialConfiguration(), mapOf(groceries to 500L), emptyList()) }
            assertFailsWith<IllegalArgumentException> { dao.saveGroup(BudgetGroup(name = "Sub group", fixedLimitMinor = 100, categoryIds = setOf(groceries))) }
            dao.saveBudgetPlan(FinancialConfiguration(), mapOf(food to 1200L, groceries to null), emptyList())
            assertEquals(1200L, dao.categoryById(food)!!.budgetMinor)
            // A category that has subs cannot become a sub.
            val travel = dao.saveCategory(Category(name = "Travel", type = TransactionType.EXPENSE))
            assertFailsWith<IllegalArgumentException> { dao.saveCategory(dao.categoryById(food)!!.toDomain().copy(parentId = travel)) }
            // Names stay unique per type, subs included.
            assertFailsWith<IllegalArgumentException> { dao.saveCategory(Category(name = "groceries", type = TransactionType.EXPENSE, parentId = travel)) }
            // Archiving a parent leaves its subs as they are.
            dao.saveCategory(dao.categoryById(food)!!.toDomain().copy(archived = true))
            assertEquals(food, dao.categoryById(groceries)!!.parentId)
            dao.deleteCategory(food, null)
            assertNull(dao.categoryById(groceries)!!.parentId)
        } finally { db.close() }
    }

    @Test fun renamedExpenseCategoryKeepsBillAndLegacyReferencesForDeletion() = runTest {
        val db = database()
        try {
            db.seedTestAccounts()
            val dao = db.ledgerDao()
            val sourceId = dao.saveCategory(Category(name = "Dining", type = TransactionType.EXPENSE))
            val incomeId = dao.saveCategory(Category(name = "Dining", type = TransactionType.INCOME))
            val legacyId = dao.upsert(transaction().copy(title = "[TEST] Legacy dining", category = "dining").toEntity())
            val billId = db.billDao().upsert(BillEntity(name = "[TEST] Dining bill", amountMinor = 300, category = "DINING", accountId = 1,
                startsOnDay = 0, repeats = "ONCE", settled = 0, status = "CONFIRMED", detected = false, sourceApp = null,
                captureId = null, remindedForDay = null, createdAtMillis = 0))
            dao.saveCategory(dao.categoryById(incomeId)!!.toDomain().copy(name = "Income dining"))
            assertEquals("DINING", db.billDao().byId(billId)!!.category)
            dao.saveCategory(dao.categoryById(sourceId)!!.toDomain().copy(name = "Restaurants"))
            assertEquals("Restaurants", db.billDao().byId(billId)!!.category)
            assertEquals(sourceId, dao.byId(legacyId)!!.categoryId)
            assertEquals("Restaurants", dao.byId(legacyId)!!.category)
            assertTrue(dao.pendingChanges().any { it.transactionId == legacyId })
            assertEquals(LedgerRepository.CategoryUsage(1, 1), dao.categoryUsage(sourceId))
            val destinationId = dao.categories().first { it.type == "EXPENSE" && it.name == "Food" }.id
            dao.deleteCategory(sourceId, destinationId)
            assertEquals("Food", db.billDao().byId(billId)!!.category)
            assertEquals(destinationId, dao.byId(legacyId)!!.categoryId)
            assertNull(dao.categoryById(sourceId))
        } finally { db.close() }
    }

    @Test fun deleteCategoryMovesRecordsAndBillsAndOnlyQueuesConfirmedRows() = runTest {
        val db = database()
        try {
            db.seedTestAccounts()
            val dao = db.ledgerDao()
            val sourceId = dao.saveCategory(Category(name = "Dining", type = TransactionType.EXPENSE, budgetMinor = 500))
            val destinationId = dao.categories().first { it.type == "EXPENSE" && it.name == "Food" }.id
            dao.saveGroup(BudgetGroup(name = "Dining group", fixedLimitMinor = 1000, categoryIds = setOf(sourceId)))
            val repository = TransactionRepositoryImpl(db.transactionDao())
            val confirmedId = repository.upsert(transaction().copy(title = "[TEST] Confirmed dining", category = "Dining", categoryId = sourceId))
            val pendingId = repository.upsert(transaction().copy(title = "[TEST] Pending dining", status = TransactionStatus.NEEDS_REVIEW,
                category = "Dining", categoryId = sourceId, amountMinor = 250))
            db.billDao().upsert(BillEntity(name = "[TEST] Dining bill", amountMinor = 300, category = "Dining", accountId = 1,
                startsOnDay = 0, repeats = "ONCE", settled = 0, status = "CONFIRMED", detected = false, sourceApp = null,
                captureId = null, remindedForDay = null, createdAtMillis = 0))
            assertEquals(LedgerRepository.CategoryUsage(2, 1), dao.categoryUsage(sourceId))
            assertFailsWith<IllegalArgumentException> { dao.deleteCategory(sourceId, null) }
            assertNotNull(dao.categoryById(sourceId))
            dao.deleteCategory(sourceId, destinationId)
            val confirmed = repository.byId(confirmedId)!!
            val pending = repository.byId(pendingId)!!
            assertEquals(destinationId, confirmed.categoryId)
            assertEquals("Food", confirmed.category)
            assertEquals(100L, confirmed.amountMinor)
            assertEquals(TransactionStatus.CONFIRMED, confirmed.status)
            assertEquals(destinationId, pending.categoryId)
            assertEquals(TransactionStatus.NEEDS_REVIEW, pending.status)
            assertEquals("Food", db.billDao().byId(1)!!.category)
            assertTrue(dao.pendingChanges().any { it.transactionId == confirmedId })
            assertFalse(dao.pendingChanges().any { it.transactionId == pendingId })
            assertNull(dao.categoryById(sourceId))
            assertFalse(dao.observeBudgetGroupCategories().first().any { it.categoryId == sourceId })
            val shoppingId = dao.categories().first { it.type == "EXPENSE" && it.name == "Shopping" }.id
            dao.deleteCategory(shoppingId, null)
            dao.seedCategories()
            assertNull(dao.categories().find { it.name == "Dining" && it.type == "EXPENSE" })
            assertNull(dao.categoryById(shoppingId))
            val otherId = dao.categories().first { it.name == "Other" && it.type == "EXPENSE" }.id
            assertFailsWith<IllegalArgumentException> { dao.deleteCategory(otherId, null) }
            val invalidDestinationSource = dao.saveCategory(Category(name = "[TEST] Invalid destination source", type = TransactionType.EXPENSE))
            val rollbackId = repository.upsert(transaction().copy(title = "[TEST] Rollback", category = "[TEST] Invalid destination source", categoryId = invalidDestinationSource))
            val incomeDestination = dao.categories().first { it.type == "INCOME" && it.name == "Salary" }.id
            assertFailsWith<IllegalArgumentException> { dao.deleteCategory(invalidDestinationSource, incomeDestination) }
            assertNotNull(dao.categoryById(invalidDestinationSource))
            assertEquals(invalidDestinationSource, repository.byId(rollbackId)!!.categoryId)
        } finally { db.close() }
    }

    @Test fun deletingCategoryPreservesTodoScopeAndRequiresReplacement() = runTest {
        val db = database()
        try {
            db.seedTestAccounts()
            val dao = db.ledgerDao()
            val source = dao.saveCategory(Category(name = "[TEST] Promo", type = TransactionType.EXPENSE))
            val destination = dao.categories().first { it.name == "Food" && it.type == "EXPENSE" }.id
            val now = Clock.System.now()
            val day = kotlinx.datetime.LocalDate(2026, 11, 4)
            val todoId = db.plannerDao().upsertTodo(Todo(title = "[TEST] Spending", period = TodoPeriod.MONTHLY,
                kind = TodoKind.SPEND_TOTAL, categoryId = source, targetMinor = 100,
                startedOn = day, createdAt = now).toEntity())
            assertFailsWith<IllegalArgumentException> { dao.deleteCategory(source, null) }
            assertNotNull(dao.categoryById(source))
            dao.deleteCategory(source, destination)
            assertEquals(destination, db.plannerDao().todo(todoId)!!.categoryId)
            assertNull(dao.categoryById(source))
        } finally { db.close() }
    }

    @Test fun unresolvedDraftsSurviveRawExpiryAndConfirmExactlyOnce() = runTest {
        val db = database()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val at = Clock.System.now() - (RawCapture.DEFAULT_RETENTION_DAYS * 24 + 1).hours
            val capture = RawCapture(sourceApp = "Bank", capturedAt = at, body = "private notification",
                result = CaptureResult.NEEDS_REVIEW, reason = "Choose account", fingerprint = "draft-fingerprint")
            val draft = CapturedDraft(title = "Purchase", amountMinor = 1234, type = TransactionType.EXPENSE,
                inbound = false, occurredAt = at, sourceApp = "bank", accountHint = "1234")
            assertTrue(captures.recordDraft(capture, draft) > 0)
            assertEquals(-1L, captures.recordDraft(capture, draft))
            assertTrue(db.transactionDao().observeAll().first().isEmpty())
            assertNull(captures.observeLog().first().single().body)
            captures.purgeExpired()
            assertTrue(captures.observeLog().first().isEmpty())
            val saved = db.ledgerDao().drafts().single()
            assertEquals(1234L, saved.amountMinor)
            assertEquals("1234", saved.accountHint)
            val transactionId = db.ledgerDao().confirmDraft(saved.id, transaction().copy(amountMinor = saved.amountMinor).toEntity())
            assertTrue(db.ledgerDao().drafts().isEmpty())
            assertEquals("CONFIRMED", db.transactionDao().byId(transactionId)!!.status)
            assertFailsWith<IllegalStateException> { db.ledgerDao().confirmDraft(saved.id, transaction().toEntity()) }
        } finally { db.close() }
    }

    @Test fun purgeFollowsTheChosenRetention() = runTest {
        val db = database()
        try {
            val prefs = AppPreferences(object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
                private val state = kotlinx.coroutines.flow.MutableStateFlow<androidx.datastore.preferences.core.Preferences>(androidx.datastore.preferences.core.emptyPreferences())
                override val data = state
                override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                    transform(state.value).also { state.value = it }
            })
            val captures = CaptureRepositoryImpl(db.rawCaptureDao(), preferences = prefs)
            listOf(1, 10, 40).forEach { captures.record(RawCapture(sourceApp = "[TEST] $it", capturedAt = Clock.System.now() - (it * 24).hours,
                body = null, result = CaptureResult.UNRECOGNIZED, reason = "[TEST]")) }
            captures.purgeExpired()
            assertEquals(listOf("[TEST] 1", "[TEST] 10"), captures.observeLog().first().map { it.sourceApp })
            prefs.setLogRetentionDays(7)
            captures.purgeExpired()
            assertEquals(listOf("[TEST] 1"), captures.observeLog().first().map { it.sourceApp })
            val unreadable = AppPreferences(object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> {
                override val data = kotlinx.coroutines.flow.flow<androidx.datastore.preferences.core.Preferences> { throw java.io.IOException("[TEST]") }
                override suspend fun updateData(transform: suspend (androidx.datastore.preferences.core.Preferences) -> androidx.datastore.preferences.core.Preferences) =
                    throw java.io.IOException("[TEST]")
            })
            captures.record(RawCapture(sourceApp = "[TEST] 40", capturedAt = Clock.System.now() - (40 * 24).hours,
                body = null, result = CaptureResult.UNRECOGNIZED, reason = "[TEST]"))
            CaptureRepositoryImpl(db.rawCaptureDao(), preferences = unreadable).purgeExpired()
            assertEquals(2, captures.observeLog().first().size)
        } finally { db.close() }
    }

    @Test fun preferenceImportIsIdempotentAndPreservesReconciliationCutoff() = runTest {
        val db = database()
        try {
            val at = Instant.fromEpochMilliseconds(12345)
            val balances = mapOf("wallet" to ManualBalance(90000, at))
            val budgets = mapOf("Food" to 3000L)
            db.ledgerDao().importPreferences(balances, budgets)
            val account = db.ledgerDao().accounts().single()
            assertEquals(90000L, account.balanceMinor)
            assertEquals(12345L, account.balanceAsOfMillis)
            db.ledgerDao().saveAccount(account.toDomain(db.ledgerDao().links()).copy(balanceMinor = 50000, linkedApps = emptySet()))
            db.ledgerDao().importPreferences(balances, budgets)
            assertEquals(50000L, db.ledgerDao().accounts().single().balanceMinor)
            assertEquals(3000L, db.ledgerDao().categories().single { it.name == "Food" }.budgetMinor)
            assertEquals(2, db.ledgerDao().categories().count { it.name == "Other" })
        } finally { db.close() }
    }

    private val surplus = Rollover(RolloverPolicy.SURPLUS, LocalDate(2026, 11, 1), 500)

    private suspend fun LedgerDao.rolloverOf(id: Long) = observeCategories().first().single { it.id == id }.toDomain().rollover

    @Test fun budgetPlanPersistsCategoryRollover() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val id = dao.saveCategory(Category(name = "[TEST] Coffee", type = TransactionType.EXPENSE, budgetMinor = 1000))
            dao.saveBudgetPlan(FinancialConfiguration(), mapOf(id to 1000L), emptyList(), mapOf(id to surplus))
            assertEquals(surplus, dao.rolloverOf(id))
        } finally { db.close() }
    }

    @Test fun categoryEditorKeepsStoredRollover() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val id = dao.saveCategory(Category(name = "[TEST] Coffee", type = TransactionType.EXPENSE, budgetMinor = 1000))
            dao.saveBudgetPlan(FinancialConfiguration(), mapOf(id to 1000L), emptyList(), mapOf(id to surplus))
            dao.saveCategory(Category(id, "[TEST] Cafes", TransactionType.EXPENSE, budgetMinor = 1000))
            assertEquals("[TEST] Cafes", dao.categoryById(id)!!.name)
            assertEquals(surplus, dao.rolloverOf(id))
        } finally { db.close() }
    }

    @Test fun clearingTheLimitResetsRollover() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val id = dao.saveCategory(Category(name = "[TEST] Coffee", type = TransactionType.EXPENSE, budgetMinor = 1000))
            dao.saveBudgetPlan(FinancialConfiguration(), mapOf(id to 1000L), emptyList(), mapOf(id to surplus))
            dao.saveBudgetPlan(FinancialConfiguration(), mapOf(id to null), emptyList())
            assertNull(dao.categoryById(id)!!.budgetMinor)
            assertEquals(Rollover(), dao.rolloverOf(id))
        } finally { db.close() }
    }

    @Test fun archivingACategoryResetsRollover() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val id = dao.saveCategory(Category(name = "[TEST] Coffee", type = TransactionType.EXPENSE, budgetMinor = 1000))
            dao.saveBudgetPlan(FinancialConfiguration(), mapOf(id to 1000L), emptyList(), mapOf(id to surplus))
            dao.saveCategory(dao.categoryById(id)!!.toDomain().copy(archived = true))
            assertEquals(Rollover(), dao.rolloverOf(id))
        } finally { db.close() }
    }

    @Test fun groupingACategoryClearsItsBudgetAndRolloverAndStoresTheGroupRollover() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val id = dao.saveCategory(Category(name = "[TEST] Coffee", type = TransactionType.EXPENSE, budgetMinor = 1000))
            dao.saveBudgetPlan(FinancialConfiguration(), mapOf(id to 1000L), emptyList(), mapOf(id to surplus))
            val groupRollover = Rollover(RolloverPolicy.BOTH, LocalDate(2026, 11, 1), -300)
            dao.saveBudgetPlan(FinancialConfiguration(), emptyMap(),
                listOf(BudgetGroup(name = "[TEST] Group", fixedLimitMinor = 2000, categoryIds = setOf(id), rollover = groupRollover)))
            assertNull(dao.categoryById(id)!!.budgetMinor)
            assertEquals(Rollover(), dao.rolloverOf(id))
            assertEquals(groupRollover, dao.observeBudgetGroups().first().single().toDomain(emptyList()).rollover)
        } finally { db.close() }
    }

    @Test fun financialConfigurationRoundTripsPeriodAndCapRollover() = runTest {
        val db = database()
        try {
            val dao = db.ledgerDao()
            val period = BudgetPeriod(BudgetCadence.WEEKLY, LocalDate(2026, 11, 16))
            val config = FinancialConfiguration(monthlyCapMinor = 100_000, period = period,
                capRollover = Rollover(RolloverPolicy.BOTH, LocalDate(2026, 11, 16), -200))
            dao.saveBudgetPlan(config, emptyMap(), emptyList())
            assertEquals(config, dao.financialConfig().toDomain())
            dao.saveBudgetPlan(config.copy(monthlyCapMinor = null), emptyMap(), emptyList())
            val cleared = dao.financialConfig().toDomain()
            assertNull(cleared.monthlyCapMinor)
            assertEquals(period, cleared.period)
            assertEquals(Rollover(), cleared.capRollover)
        } finally { db.close() }
    }

    @Test fun sameAppTransferPairsByDistinctAccountsAndAmbiguousPairsRemainSeparate() = runTest {
        val db = database()
        try {
            db.seedTestAccounts()
            val captures = CaptureRepositoryImpl(db.rawCaptureDao())
            val at = Clock.System.now()
            fun capture(key: String) = RawCapture(sourceApp = "Bank", capturedAt = at, body = null,
                result = CaptureResult.NEEDS_REVIEW, reason = "Parsed", fingerprint = key)
            fun draft(account: Long, inbound: Boolean) = CapturedDraft(title = "Transfer", amountMinor = 1000,
                type = TransactionType.TRANSFER, inbound = inbound, occurredAt = at, sourceApp = "same.bank",
                accountId = account)
            captures.recordDraft(capture("out"), draft(1, false))
            assertEquals(1, db.ledgerDao().drafts().size)
            captures.recordDraft(capture("in"), draft(2, true))
            val transfer = db.transactionDao().observeAll().first().single()
            assertEquals(1L, transfer.accountId)
            assertEquals(2L, transfer.toAccountId)
            assertEquals("CONFIRMED", transfer.status)
            assertTrue(db.ledgerDao().drafts().isEmpty())
            assertEquals(transfer.id, db.transactionDao().pendingChanges().single().transactionId)
        } finally { db.close() }
    }
}
