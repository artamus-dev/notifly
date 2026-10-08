package ph.notifly.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import ph.notifly.domain.model.*
import kotlin.time.Instant

@Entity(tableName = "accounts", indices = [Index(value = ["nameKey"], unique = true)])
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val nameKey: String,
    val type: String, val cardType: String?, val lastFour: String?, val freeTransfer: Boolean,
    val balanceMinor: Long, val balanceAsOfMillis: Long, val dueDate: Int?, val statementDate: Int?,
    val archived: Boolean = false, val legacyPackage: String? = null, val preferencesImported: Boolean = false,
    val creditLimitMinor: Long? = null, val excludedFromBalance: Boolean = false,
)

@Entity(tableName = "account_apps", primaryKeys = ["accountId", "packageName"], foreignKeys = [
    ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.CASCADE)])
data class AccountAppEntity(val accountId: Long, val packageName: String)

@Entity(tableName = "categories", indices = [Index(value = ["type", "nameKey"], unique = true)])
data class CategoryEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val nameKey: String, val type: String, val archived: Boolean = false,
    val budgetMinor: Long? = null, val preferencesImported: Boolean = false)

@Entity(tableName = "budget_groups")
data class BudgetGroupEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String,
    val fixedLimitMinor: Long?, val incomeBasisPoints: Int?)

@Entity(tableName = "budget_group_categories", primaryKeys = ["categoryId"], foreignKeys = [
    ForeignKey(entity = BudgetGroupEntity::class, parentColumns = ["id"], childColumns = ["groupId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("groupId")])
data class BudgetGroupCategoryEntity(val categoryId: Long, val groupId: Long)

@Entity(tableName = "financial_config")
data class FinancialConfigEntity(@PrimaryKey val id: Int = 1, val monthlyCapMinor: Long? = null, val plannedIncomeMinor: Long? = null,
    @ColumnInfo(defaultValue = "0") val legacyMonthlyBudgetImported: Boolean = false)

@Entity(tableName = "record_identity_aliases", primaryKeys = ["entityType", "recordId", "originId"])
data class RecordIdentityAliasEntity(val entityType: String, val recordId: Long, val originId: String)

// Structured drafts deliberately outlive the optional 24-hour raw capture log.
@Entity(tableName = "captured_drafts")
data class CapturedDraftEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0,
    val captureId: Long?, val title: String, val amountMinor: Long, val type: String,
    val inbound: Boolean?, val occurredAtMillis: Long, val sourceApp: String,
    val accountId: Long?, val toAccountId: Long?, val accountHint: String?,
    @androidx.room.ColumnInfo(defaultValue = "0") val feeMinor: Long = 0)

/**
 * Restores an account using only [links] with its ID, collapsing duplicate package names.
 * @throws IllegalArgumentException if the stored type is not an [AccountType] name.
 */
fun AccountEntity.toDomain(links: List<AccountAppEntity>) = Account(id, name, AccountType.valueOf(type),
    cardType, lastFour, freeTransfer, balanceMinor, Instant.fromEpochMilliseconds(balanceAsOfMillis),
    dueDate, statementDate, archived, links.filter { it.accountId == id }.map { it.packageName }.toSet(), creditLimitMinor,
    excludedFromBalance)
fun CategoryEntity.toDomain() = Category(id, name, TransactionType.valueOf(type), archived, budgetMinor)
fun BudgetGroupEntity.toDomain(members: List<BudgetGroupCategoryEntity>) = BudgetGroup(id, name, fixedLimitMinor,
    incomeBasisPoints, members.map { it.categoryId }.toSet())
fun CapturedDraftEntity.toDomain() = CapturedDraft(id, captureId, title, amountMinor,
    TransactionType.valueOf(type), inbound, Instant.fromEpochMilliseconds(occurredAtMillis), sourceApp,
    accountId, toAccountId, accountHint, feeMinor)
fun CapturedDraft.toEntity() = CapturedDraftEntity(id, captureId, title, amountMinor, type.name,
    inbound, occurredAt.toEpochMilliseconds(), sourceApp, accountId, toAccountId, accountHint, feeMinor)

@Dao
interface LedgerDao : TransactionDao {
    @Query("SELECT * FROM accounts ORDER BY archived, name COLLATE NOCASE")
    fun observeAccounts(): Flow<List<AccountEntity>>
    @Query("SELECT * FROM accounts") suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM account_apps") fun observeLinks(): Flow<List<AccountAppEntity>>
    @Query("SELECT * FROM account_apps") suspend fun links(): List<AccountAppEntity>
    @Query("SELECT * FROM categories ORDER BY archived, id") fun observeCategories(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM categories") suspend fun categories(): List<CategoryEntity>
    @Query("SELECT * FROM budget_groups ORDER BY id") fun observeBudgetGroups(): Flow<List<BudgetGroupEntity>>
    @Query("SELECT * FROM budget_group_categories") fun observeBudgetGroupCategories(): Flow<List<BudgetGroupCategoryEntity>>
    @Query("SELECT * FROM financial_config WHERE id = 1") fun observeFinancialConfig(): Flow<FinancialConfigEntity?>
    @Query("SELECT * FROM financial_config WHERE id = 1") suspend fun financialConfig(): FinancialConfigEntity?
    @Upsert suspend fun saveBudgetGroup(group: BudgetGroupEntity): Long
    @Upsert suspend fun saveFinancialConfig(config: FinancialConfigEntity)
    @Query("DELETE FROM budget_group_categories WHERE groupId = :groupId") suspend fun clearGroupCategories(groupId: Long)
    @Insert suspend fun insertGroupCategories(members: List<BudgetGroupCategoryEntity>)
    @Query("DELETE FROM budget_groups WHERE id = :id") suspend fun deleteBudgetGroup(id: Long)
    @Query("SELECT * FROM budget_group_categories WHERE categoryId = :categoryId") suspend fun categoryGroup(categoryId: Long): BudgetGroupCategoryEntity?
    @androidx.room.Transaction
    suspend fun importMonthlyBudgetPreference(value: Long?) {
        val current = financialConfig() ?: FinancialConfigEntity()
        if (!current.legacyMonthlyBudgetImported) saveFinancialConfig(current.copy(monthlyCapMinor = value, legacyMonthlyBudgetImported = true))
    }
    @androidx.room.Transaction
    suspend fun initializeFinancialConfig() { if (financialConfig() == null) saveFinancialConfig(FinancialConfigEntity()) }
    @androidx.room.Transaction
    suspend fun saveGroup(group: BudgetGroup): Long {
        group.validate()
        val categories = categories().filter { it.type == "EXPENSE" }.associateBy { it.id }
        require(group.categoryIds.all { it in categories }) { "Choose existing expense categories." }
        group.categoryIds.forEach { id ->
            val existing = categoryGroup(id)
            require(existing == null || existing.groupId == group.id) { "A category can belong to one budget group." }
        }
        val id = if (group.id == 0L) saveBudgetGroup(BudgetGroupEntity(name = group.name.trim(), fixedLimitMinor = group.fixedLimitMinor,
            incomeBasisPoints = group.incomeBasisPoints)) else {
            saveBudgetGroup(BudgetGroupEntity(group.id, group.name.trim(), group.fixedLimitMinor, group.incomeBasisPoints)); group.id
        }
        clearGroupCategories(id)
        insertGroupCategories(group.categoryIds.map { BudgetGroupCategoryEntity(it, id) })
        group.categoryIds.forEach { categoryId ->
            val category = categories.getValue(categoryId)
            if (category.budgetMinor != null) upsertCategory(category.copy(budgetMinor = null, preferencesImported = true))
        }
        return id
    }
    @androidx.room.Transaction
    suspend fun saveBudgetPlan(config: FinancialConfiguration, budgets: Map<Long, Long?>, groups: List<BudgetGroup>) {
        config.validate()
        require(groups.flatMap { it.categoryIds }.distinct().size == groups.sumOf { it.categoryIds.size }) {
            "A category can belong to one budget group."
        }
        val currentCategories = categories().associateBy { it.id }
        require(budgets.keys.all { it in currentCategories }) { "A category no longer exists. Reload budgets and try again." }
        budgets.forEach { (id, amount) ->
            val category = currentCategories.getValue(id)
            require(category.type == "EXPENSE" && (amount == null || amount > 0))
            upsertCategory(category.copy(budgetMinor = amount, preferencesImported = true))
        }
        val groupIds = groups.mapNotNull { it.id.takeIf { id -> id > 0 } }.toSet()
        val existingGroups = observeBudgetGroups().first()
        existingGroups.filter { it.id !in groupIds }.forEach { deleteBudgetGroup(it.id) }
        existingGroups.filter { it.id in groupIds }.forEach { clearGroupCategories(it.id) }
        groups.forEach { saveGroup(it) }
        saveFinancialConfiguration(config)
    }
    @androidx.room.Transaction
    suspend fun saveFinancialConfiguration(config: FinancialConfiguration) {
        config.validate()
        val groups = observeBudgetGroups().first()
        val memberships = observeBudgetGroupCategories().first().groupBy { it.groupId }
        val grouped = memberships.values.flatten().map { it.categoryId }.toSet()
        var allocated = 0L
        categories().filter { it.type == "EXPENSE" && it.id !in grouped }.forEach { category ->
            val amount = category.budgetMinor ?: return@forEach
            require(allocated <= Long.MAX_VALUE - amount) { "Budget allocations are too large." }
            allocated += amount
        }
        groups.forEach { entity ->
            val amount = entity.toDomain(memberships[entity.id].orEmpty()).limit(config.plannedIncomeMinor)
                ?: error("Set planned monthly income before using percentage budget groups.")
            require(allocated <= Long.MAX_VALUE - amount) { "Budget allocations are too large." }
            allocated += amount
        }
        require(config.monthlyCapMinor == null || allocated <= config.monthlyCapMinor) {
            "Groups and category budgets add up to more than the monthly allocation cap. Raise it or lower an allocation."
        }
        saveFinancialConfig(FinancialConfigEntity(monthlyCapMinor = config.monthlyCapMinor,
            plannedIncomeMinor = config.plannedIncomeMinor, legacyMonthlyBudgetImported = true))
    }
    @Query("SELECT * FROM captured_drafts ORDER BY occurredAtMillis DESC") fun observeDrafts(): Flow<List<CapturedDraftEntity>>
    @Query("SELECT * FROM captured_drafts") suspend fun drafts(): List<CapturedDraftEntity>
    @Query("SELECT * FROM captured_drafts WHERE id = :id") suspend fun draft(id: Long): CapturedDraftEntity?
    @Upsert suspend fun upsertAccount(account: AccountEntity): Long
    @Upsert suspend fun upsertCategory(category: CategoryEntity): Long
    @Insert suspend fun insertLinks(links: List<AccountAppEntity>)
    @Query("DELETE FROM account_apps WHERE accountId = :id") suspend fun clearLinks(id: Long)
    @Query("SELECT EXISTS(SELECT 1 FROM allowed_apps WHERE packageName = :pkg AND finance = 1)") suspend fun financeApp(pkg: String): Boolean
    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :id OR toAccountId = :id") suspend fun references(id: Long): Int
    @Query("DELETE FROM accounts WHERE id = :id") suspend fun removeAccount(id: Long)
    @Query("DELETE FROM captured_drafts WHERE id = :id") suspend fun deleteDraft(id: Long)
    @Insert suspend fun insertDraft(draft: CapturedDraftEntity): Long
    @Query("UPDATE transactions SET category = :name WHERE categoryId = :id") suspend fun renameTransactions(id: Long, name: String)
    @Query("INSERT OR REPLACE INTO pending_changes(transactionId, operation) SELECT id, 'UPSERT' FROM transactions WHERE categoryId = :id AND status = 'CONFIRMED' AND currency = 'PHP'")
    suspend fun enqueueCategoryRename(id: Long)

    /**
     * Saves account details and replaces app links in one transaction, returning the account ID.
     * An ID of zero creates an account. Names and card networks are trimmed; a null credit limit clears it.
     * Database errors, including duplicate normalized names, propagate.
     *
     * @throws IllegalArgumentException if [Account.validate] fails, an account with transactions changes
     * between assets and card debt, or a new app link is not a finance app. Existing links may be retained.
     */
    @androidx.room.Transaction
    suspend fun saveAccount(account: Account): Long {
        account.validate()
        val previous = accountById(account.id)
        require(previous == null || references(account.id) == 0 ||
            (previous.type == "CARD") == (account.type == AccountType.CARD)) { "An account with transactions cannot change between assets and card debt." }
        account.linkedApps.forEach { pkg ->
            require(financeApp(pkg) || links().any { it.accountId == account.id && it.packageName == pkg }) { "Choose a finance app to link." }
        }
        val inserted = upsertAccount(AccountEntity(account.id, account.name.trim(), account.name.trim().lowercase(),
            account.type.name, account.cardType?.trim()?.takeIf { it.isNotEmpty() }, account.lastFour,
            account.freeTransfer, account.balanceMinor, account.balanceAsOf.toEpochMilliseconds(), account.dueDate,
            account.statementDate, account.archived, previous?.legacyPackage, previous?.preferencesImported ?: true,
            account.creditLimitMinor, account.excludedFromBalance))
        val id = account.id.takeIf { it != 0L } ?: inserted
        clearLinks(id)
        insertLinks(account.linkedApps.map { AccountAppEntity(id, it) })
        return id
    }

    @androidx.room.Transaction
    suspend fun deleteAccount(id: Long) {
        require(references(id) == 0 && drafts().none { it.accountId == id || it.toAccountId == id }) { "Archive accounts that have transactions or drafts." }
        clearLinks(id)
        removeAccount(id)
    }

    @androidx.room.Transaction
    suspend fun saveCategory(category: Category): Long {
        require(category.name.isNotBlank() && category.type != TransactionType.TRANSFER)
        require(category.budgetMinor == null || (category.type == TransactionType.EXPENSE && category.budgetMinor > 0))
        val previous = categoryById(category.id)
        require(previous == null || previous.type == category.type.name)
        require(previous?.name != "Other" || (category.name == "Other" && !category.archived)) { "Keep Other available." }
        val name = category.name.trim()
        val inserted = upsertCategory(CategoryEntity(category.id, name, name.lowercase(), category.type.name,
            category.archived, category.budgetMinor, previous?.preferencesImported ?: true))
        val id = category.id.takeIf { it != 0L } ?: inserted
        renameTransactions(id, name)
        if (previous?.name != null && previous.name != name) enqueueCategoryRename(id)
        return id
    }

    @androidx.room.Transaction
    suspend fun confirmDraft(id: Long, entity: TransactionEntity): Long {
        val draft = draft(id) ?: error("Draft no longer exists.")
        require(entity.id == 0L && entity.status == "CONFIRMED")
        val saved = saveLocally(entity.copy(captureId = draft.captureId))
        deleteDraft(id)
        return saved
    }

    @androidx.room.Transaction
    suspend fun importPreferences(balances: Map<String, ManualBalance>, budgets: Map<String, Long>) {
        balances.forEach { (pkg, balance) ->
            val existing = accounts().find { it.legacyPackage == pkg }
            if (existing == null) {
                val id = upsertAccount(AccountEntity(name = pkg, nameKey = pkg.lowercase(), type = "WALLET",
                    cardType = null, lastFour = null, freeTransfer = false, balanceMinor = balance.minor,
                    balanceAsOfMillis = balance.setAt.toEpochMilliseconds(), dueDate = null, statementDate = null,
                    legacyPackage = pkg, preferencesImported = true))
                insertLinks(listOf(AccountAppEntity(id, pkg)))
            } else if (!existing.preferencesImported) {
                upsertAccount(existing.copy(balanceMinor = balance.minor,
                    balanceAsOfMillis = balance.setAt.toEpochMilliseconds(), preferencesImported = true))
            }
        }
        budgets.forEach { (name, budget) ->
            val category = categoryForName(name, "EXPENSE")
            if (!category.preferencesImported) upsertCategory(category.copy(budgetMinor = budget, preferencesImported = true))
        }
        seedCategories()
    }

    @androidx.room.Transaction
    suspend fun seedCategories() {
        DEFAULT_EXPENSE_CATEGORIES.forEach { categoryForName(it, "EXPENSE") }
        DEFAULT_INCOME_CATEGORIES.forEach { categoryForName(it, "INCOME") }
    }
}
