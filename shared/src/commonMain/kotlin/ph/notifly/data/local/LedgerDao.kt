package ph.notifly.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import kotlin.time.Instant

@Entity(tableName = "accounts", indices = [Index(value = ["nameKey"], unique = true)])
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val nameKey: String,
    val type: String, val cardType: String?, val lastFour: String?, val freeTransfer: Boolean,
    val balanceMinor: Long, val balanceAsOfMillis: Long, val dueDate: Int?, val statementDate: Int?,
    val archived: Boolean = false, val legacyPackage: String? = null, val preferencesImported: Boolean = false,
    val creditLimitMinor: Long? = null, val excludedFromBalance: Boolean = false,
    @ColumnInfo(defaultValue = "0") val pinned: Boolean = false,
    @ColumnInfo(defaultValue = "'PHP'") val currency: String = "PHP",
)

@Entity(tableName = "account_apps", primaryKeys = ["accountId", "packageName"], foreignKeys = [
    ForeignKey(entity = AccountEntity::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.CASCADE)])
data class AccountAppEntity(val accountId: Long, val packageName: String, @ColumnInfo(defaultValue = "0") val isPrimary: Boolean = false)

@Entity(tableName = "categories", indices = [Index(value = ["type", "nameKey"], unique = true)])
data class CategoryEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val nameKey: String, val type: String, val archived: Boolean = false,
    val budgetMinor: Long? = null, val preferencesImported: Boolean = false, val parentId: Long? = null,
    @ColumnInfo(defaultValue = "'RESET'") val rollover: String = "RESET", val rolloverStartDay: Long? = null,
    @ColumnInfo(defaultValue = "0") val carryMinor: Long = 0,
    @ColumnInfo(defaultValue = "0") val countsAsFees: Boolean = false)

@Entity(tableName = "budget_groups")
data class BudgetGroupEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String,
    val fixedLimitMinor: Long?, val incomeBasisPoints: Int?,
    @ColumnInfo(defaultValue = "'RESET'") val rollover: String = "RESET", val rolloverStartDay: Long? = null,
    @ColumnInfo(defaultValue = "0") val carryMinor: Long = 0)

@Entity(tableName = "budget_group_categories", primaryKeys = ["categoryId"], foreignKeys = [
    ForeignKey(entity = BudgetGroupEntity::class, parentColumns = ["id"], childColumns = ["groupId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = CategoryEntity::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("groupId")])
data class BudgetGroupCategoryEntity(val categoryId: Long, val groupId: Long)

@Entity(tableName = "financial_config")
data class FinancialConfigEntity(@PrimaryKey val id: Int = 1, val monthlyCapMinor: Long? = null, val plannedIncomeMinor: Long? = null,
    @ColumnInfo(defaultValue = "0") val legacyMonthlyBudgetImported: Boolean = false,
    @ColumnInfo(defaultValue = "'MONTHLY'") val budgetCadence: String = "MONTHLY",
    @ColumnInfo(defaultValue = "19723") val budgetAnchorDay: Long = 19723,
    @ColumnInfo(defaultValue = "'RESET'") val capRollover: String = "RESET", val capRolloverStartDay: Long? = null,
    @ColumnInfo(defaultValue = "0") val capCarryMinor: Long = 0)

@Entity(tableName = "record_identity_aliases", primaryKeys = ["entityType", "recordId", "originId"])
data class RecordIdentityAliasEntity(val entityType: String, val recordId: Long, val originId: String)

// Structured drafts deliberately outlive the optional raw capture log.
@Entity(tableName = "captured_drafts")
data class CapturedDraftEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0,
    val captureId: Long?, val title: String, val amountMinor: Long, val type: String,
    val inbound: Boolean?, val occurredAtMillis: Long, val sourceApp: String,
    val accountId: Long?, val toAccountId: Long?, val accountHint: String?,
    @androidx.room.ColumnInfo(defaultValue = "0") val feeMinor: Long = 0, val identifiers: String? = null)

/**
 * Restores an account using only [links] with its ID, collapsing duplicate package names.
 * @throws IllegalArgumentException if the stored type is not an [AccountType] name.
 */
fun AccountEntity.toDomain(links: List<AccountAppEntity>) = Account(id, name, AccountType.valueOf(type),
    cardType, lastFour, freeTransfer, balanceMinor, Instant.fromEpochMilliseconds(balanceAsOfMillis),
    dueDate, statementDate, archived, links.filter { it.accountId == id }.map { it.packageName }.toSet(),
    primaryApps = links.filter { it.accountId == id && it.isPrimary }.map { it.packageName }.toSet(),
    creditLimitMinor = creditLimitMinor, excludedFromBalance = excludedFromBalance, pinned = pinned, currency = currency)
private fun rolloverOf(policy: String, startDay: Long?, carry: Long) = Rollover(
    RolloverPolicy.entries.firstOrNull { it.name == policy } ?: RolloverPolicy.RESET,
    startDay?.let { LocalDate.fromEpochDays(it) }, carry)
private fun CategoryEntity.withRollover(r: Rollover) = copy(rollover = r.policy.name, rolloverStartDay = r.start?.toEpochDays(), carryMinor = r.startCarryMinor)
private fun BudgetGroupEntity.withRollover(r: Rollover) = copy(rollover = r.policy.name, rolloverStartDay = r.start?.toEpochDays(), carryMinor = r.startCarryMinor)
// Carry-over belongs to a limit: no limit, archived or a sub-category means it resets.
private fun CategoryEntity.carryOnlyWithLimit() =
    if (budgetMinor == null || archived || parentId != null) withRollover(Rollover()) else this
fun CategoryEntity.toDomain() = Category(id, name, TransactionType.valueOf(type), archived, budgetMinor, parentId,
    rolloverOf(rollover, rolloverStartDay, carryMinor), countsAsFees)
fun BudgetGroupEntity.toDomain(members: List<BudgetGroupCategoryEntity>) = BudgetGroup(id, name, fixedLimitMinor,
    incomeBasisPoints, members.map { it.categoryId }.toSet(), rolloverOf(rollover, rolloverStartDay, carryMinor))
fun FinancialConfigEntity?.toDomain(): FinancialConfiguration = if (this == null) FinancialConfiguration() else FinancialConfiguration(
    monthlyCapMinor, plannedIncomeMinor,
    BudgetPeriod(BudgetCadence.entries.firstOrNull { it.name == budgetCadence } ?: BudgetCadence.MONTHLY, LocalDate.fromEpochDays(budgetAnchorDay)),
    rolloverOf(capRollover, capRolloverStartDay, capCarryMinor))
fun CapturedDraftEntity.toDomain() = CapturedDraft(id, captureId, title, amountMinor,
    TransactionType.valueOf(type), inbound, Instant.fromEpochMilliseconds(occurredAtMillis), sourceApp,
    accountId, toAccountId, accountHint, feeMinor, decodeIdentifiers(identifiers))
fun CapturedDraft.toEntity() = CapturedDraftEntity(id, captureId, title, amountMinor, type.name,
    inbound, occurredAt.toEpochMilliseconds(), sourceApp, accountId, toAccountId, accountHint, feeMinor, encodeIdentifiers(identifiers))

@Dao
interface LedgerDao : TransactionDao {
    @Query("SELECT * FROM accounts ORDER BY archived, name COLLATE NOCASE")
    fun observeAccounts(): Flow<List<AccountEntity>>
    @Query("SELECT * FROM accounts") suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM account_apps") fun observeLinks(): Flow<List<AccountAppEntity>>
    @Query("SELECT * FROM account_apps") suspend fun links(): List<AccountAppEntity>
    @Query("SELECT * FROM categories ORDER BY archived, id") fun observeCategories(): Flow<List<CategoryEntity>>
    @Query("SELECT * FROM categories") suspend fun categories(): List<CategoryEntity>
    @Query("SELECT COUNT(*) FROM transactions WHERE type = :type AND (categoryId = :id OR (categoryId IS NULL AND category = :name COLLATE NOCASE))")
    suspend fun categoryTransactionCount(id: Long, name: String, type: String): Int
    @Query("SELECT COUNT(*) FROM bills WHERE category = :name COLLATE NOCASE") suspend fun categoryBillCount(name: String): Int
    @Query("SELECT * FROM transactions WHERE type = :type AND (categoryId = :id OR (categoryId IS NULL AND category = :sourceName COLLATE NOCASE))")
    suspend fun categoryTransactions(id: Long, sourceName: String, type: String): List<TransactionEntity>
    @Query("UPDATE transactions SET categoryId = :destinationId, category = :destinationName, revision = revision + 1 WHERE type = :type AND (categoryId = :id OR (categoryId IS NULL AND category = :sourceName COLLATE NOCASE))")
    suspend fun moveCategoryTransactions(id: Long, sourceName: String, type: String, destinationId: Long, destinationName: String)
    @Query("UPDATE bills SET category = :destinationName WHERE category = :sourceName COLLATE NOCASE") suspend fun moveCategoryBills(sourceName: String, destinationName: String)
    @Query("SELECT COUNT(*) FROM todos WHERE categoryId = :id") suspend fun categoryTodoCount(id: Long): Int
    @Query("UPDATE todos SET categoryId = :destinationId WHERE categoryId = :id")
    suspend fun moveCategoryTodos(id: Long, destinationId: Long)
    @Query("DELETE FROM categories WHERE id = :id") suspend fun removeCategory(id: Long)
    @Query("UPDATE categories SET parentId = NULL WHERE parentId = :id") suspend fun promoteSubcategories(id: Long)
    @Query("SELECT * FROM budget_groups ORDER BY id") fun observeBudgetGroups(): Flow<List<BudgetGroupEntity>>
    @Query("SELECT * FROM budget_group_categories") fun observeBudgetGroupCategories(): Flow<List<BudgetGroupCategoryEntity>>
    @Query("SELECT * FROM budget_groups ORDER BY id") suspend fun budgetGroups(): List<BudgetGroupEntity>
    @Query("SELECT * FROM budget_group_categories") suspend fun budgetGroupCategories(): List<BudgetGroupCategoryEntity>
    @Query("SELECT * FROM financial_config WHERE id = 1") fun observeFinancialConfig(): Flow<FinancialConfigEntity?>
    @Query("SELECT * FROM financial_config WHERE id = 1") suspend fun financialConfig(): FinancialConfigEntity?
    @Upsert suspend fun saveBudgetGroup(group: BudgetGroupEntity): Long
    @Upsert suspend fun saveFinancialConfig(config: FinancialConfigEntity)
    @Query("DELETE FROM budget_group_categories WHERE groupId = :groupId") suspend fun clearGroupCategories(groupId: Long)
    @Query("DELETE FROM budget_group_categories WHERE categoryId = :categoryId") suspend fun removeFromGroups(categoryId: Long)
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
        require(group.categoryIds.none { categories.getValue(it).parentId != null }) { "Sub-categories spend against their parent's budget." }
        group.categoryIds.forEach { id ->
            val existing = categoryGroup(id)
            require(existing == null || existing.groupId == group.id) { "A category can belong to one budget group." }
        }
        val id = if (group.id == 0L) saveBudgetGroup(BudgetGroupEntity(name = group.name.trim(), fixedLimitMinor = group.fixedLimitMinor,
            incomeBasisPoints = group.incomeBasisPoints).withRollover(group.rollover)) else {
            saveBudgetGroup(BudgetGroupEntity(group.id, group.name.trim(), group.fixedLimitMinor, group.incomeBasisPoints)
                .withRollover(group.rollover)); group.id
        }
        clearGroupCategories(id)
        insertGroupCategories(group.categoryIds.map { BudgetGroupCategoryEntity(it, id) })
        group.categoryIds.forEach { categoryId ->
            val category = categories.getValue(categoryId)
            if (category.budgetMinor != null) upsertCategory(category.copy(budgetMinor = null, preferencesImported = true).carryOnlyWithLimit())
        }
        return id
    }
    @androidx.room.Transaction
    suspend fun saveBudgetPlan(config: FinancialConfiguration, budgets: Map<Long, Long?>, groups: List<BudgetGroup>,
        rollovers: Map<Long, Rollover> = emptyMap()) {
        config.validate()
        require(groups.flatMap { it.categoryIds }.distinct().size == groups.sumOf { it.categoryIds.size }) {
            "A category can belong to one budget group."
        }
        val currentCategories = categories().associateBy { it.id }
        val planned = budgets.keys + rollovers.keys
        require(planned.all { it in currentCategories }) { "A category no longer exists. Reload budgets and try again." }
        planned.forEach { id ->
            val category = currentCategories.getValue(id)
            val amount = if (id in budgets) budgets[id] else category.budgetMinor
            require(category.type == "EXPENSE" && (amount == null || amount > 0))
            require(amount == null || category.parentId == null) { "Sub-categories spend against their parent's budget." }
            val updated = category.copy(budgetMinor = amount, preferencesImported = true)
            upsertCategory((rollovers[id]?.let { updated.withRollover(it) } ?: updated).carryOnlyWithLimit())
        }
        val groupIds = groups.mapNotNull { it.id.takeIf { id -> id > 0 } }.toSet()
        val existingGroups = budgetGroups()
        existingGroups.filter { it.id !in groupIds }.forEach { deleteBudgetGroup(it.id) }
        existingGroups.filter { it.id in groupIds }.forEach { clearGroupCategories(it.id) }
        groups.forEach { saveGroup(it) }
        saveFinancialConfiguration(config)
    }
    @androidx.room.Transaction
    suspend fun saveFinancialConfiguration(config: FinancialConfiguration) {
        config.validate()
        val groups = budgetGroups()
        val memberships = budgetGroupCategories().groupBy { it.groupId }
        val grouped = memberships.values.flatten().map { it.categoryId }.toSet()
        var allocated = 0L
        categories().filter { it.type == "EXPENSE" && it.id !in grouped }.forEach { category ->
            val amount = category.budgetMinor ?: return@forEach
            require(allocated <= Long.MAX_VALUE - amount) { "Budget allocations are too large." }
            allocated += amount
        }
        groups.forEach { entity ->
            val amount = entity.toDomain(memberships[entity.id].orEmpty()).limit(config.plannedIncomeMinor)
                ?: error("Set planned income before using percentage budget groups.")
            require(allocated <= Long.MAX_VALUE - amount) { "Budget allocations are too large." }
            allocated += amount
        }
        require(config.monthlyCapMinor == null || allocated <= config.monthlyCapMinor) {
            "Groups and category budgets add up to more than the allocation cap. Raise it or lower an allocation."
        }
        val capRollover = if (config.monthlyCapMinor == null) Rollover() else config.capRollover
        saveFinancialConfig(FinancialConfigEntity(monthlyCapMinor = config.monthlyCapMinor,
            plannedIncomeMinor = config.plannedIncomeMinor, legacyMonthlyBudgetImported = true,
            budgetCadence = config.period.cadence.name, budgetAnchorDay = config.period.anchor.toEpochDays(),
            capRollover = capRollover.policy.name, capRolloverStartDay = capRollover.start?.toEpochDays(),
            capCarryMinor = capRollover.startCarryMinor))
    }
    @Query("SELECT * FROM captured_drafts ORDER BY occurredAtMillis DESC") fun observeDrafts(): Flow<List<CapturedDraftEntity>>
    @Query("SELECT * FROM captured_drafts") suspend fun drafts(): List<CapturedDraftEntity>
    @Query("SELECT * FROM captured_drafts WHERE id = :id") suspend fun draft(id: Long): CapturedDraftEntity?
    @Upsert suspend fun upsertAccountRow(account: AccountEntity): Long
    @androidx.room.Transaction
    suspend fun upsertAccount(account: AccountEntity): Long {
        val old = accountById(account.id)
        if (old != null && (old.balanceMinor != account.balanceMinor || old.balanceAsOfMillis != account.balanceAsOfMillis || old.type != account.type))
            invalidateAccountReconciliations(account.id)
        return upsertAccountRow(account)
    }
    @Upsert suspend fun upsertCategory(category: CategoryEntity): Long
    @Insert suspend fun insertLinks(links: List<AccountAppEntity>)
    @Query("DELETE FROM account_apps WHERE accountId = :id") suspend fun clearLinks(id: Long)
    @Query("UPDATE account_apps SET isPrimary = 0 WHERE packageName = :pkg AND accountId != :id") suspend fun clearPrimary(pkg: String, id: Long)
    @Query("SELECT EXISTS(SELECT 1 FROM allowed_apps WHERE packageName = :pkg AND finance = 1)") suspend fun financeApp(pkg: String): Boolean
    @Query("SELECT COUNT(*) FROM transactions WHERE accountId = :id OR toAccountId = :id") suspend fun references(id: Long): Int
    @Query("DELETE FROM accounts WHERE id = :id") suspend fun removeAccountRow(id: Long)
    @androidx.room.Transaction
    suspend fun removeAccount(id: Long) { invalidateAccountReconciliations(id); removeAccountRow(id) }
    @Query("""SELECT (SELECT COUNT(*) FROM bills WHERE accountId = :id) + (SELECT COUNT(*) FROM goals WHERE accountId = :id) +
        (SELECT COUNT(*) FROM todos WHERE accountId = :id) + (SELECT COUNT(*) FROM merchant_rules WHERE accountId = :id) +
        (SELECT COUNT(*) FROM expected_incomes WHERE accountId = :id) + (SELECT COUNT(*) FROM debts WHERE cardAccountId = :id) +
        (SELECT COUNT(*) FROM captured_drafts WHERE accountId = :id OR toAccountId = :id)""")
    suspend fun planReferences(id: Long): Int
    @Query("SELECT COUNT(*) FROM debts WHERE cardAccountId = :id") suspend fun cardPlans(id: Long): Int
    @Query("SELECT COUNT(*) FROM card_statements WHERE cardAccountId = :id") suspend fun cardStatements(id: Long): Int
    @Query("DELETE FROM card_statements WHERE cardAccountId = :id") suspend fun clearStatements(id: Long)
    @Query("SELECT COUNT(*) FROM card_statement_drafts WHERE cardAccountId = :id") suspend fun statementDrafts(id: Long): Int
    @Query("DELETE FROM card_statement_drafts WHERE cardAccountId = :id") suspend fun clearStatementDrafts(id: Long)
    @Query("DELETE FROM captured_drafts WHERE id = :id") suspend fun deleteDraft(id: Long)
    @Insert suspend fun insertDraft(draft: CapturedDraftEntity): Long
    @Query("UPDATE transactions SET category = :name, revision = revision + 1 WHERE categoryId = :id AND category != :name")
    suspend fun renameTransactions(id: Long, name: String)
    @Query("INSERT OR REPLACE INTO pending_changes(transactionId, operation) SELECT id, 'UPSERT' FROM transactions WHERE categoryId = :id AND status = 'CONFIRMED' AND currency = 'PHP'")
    suspend fun enqueueCategoryRename(id: Long)
    /**
     * Queues confirmed peso rows of one account, or of all when null, so the server gets current account names. Rows with an
     * undecided server version are left alone: queuing one would show it as also changed on this phone.
     */
    @Query("""INSERT OR REPLACE INTO pending_changes(transactionId, operation) SELECT id, 'UPSERT' FROM transactions
        WHERE status = 'CONFIRMED' AND currency = 'PHP' AND (:accountId IS NULL OR accountId = :accountId OR toAccountId = :accountId)
        AND id NOT IN (SELECT transactionId FROM sync_records WHERE transactionId IS NOT NULL AND state IN ('WAITING', 'INVALID'))""")
    suspend fun enqueueAccountNames(accountId: Long?)

    /**
     * Saves account details and replaces app links in one transaction, returning the account ID.
     * An ID of zero creates an account. Names and card networks are trimmed; a null credit limit clears it.
     * Database errors, including duplicate normalized names, propagate.
     *
     * @throws IllegalArgumentException if [Account.validate] fails, an account with transactions changes
     * between assets and card debt, a card with installment plans, statements or statement drafts stops being a card, or a new app
     * link is not a finance app, or an account with transactions or plan references changes currency. Existing links may be retained.
     */
    @androidx.room.Transaction
    suspend fun saveAccount(account: Account): Long {
        account.validate()
        val previous = accountById(account.id)
        require(previous == null || references(account.id) == 0 ||
            (previous.type == "CARD") == (account.type == AccountType.CARD)) { "An account with transactions cannot change between assets and card debt." }
        require(previous?.type != "CARD" || account.type == AccountType.CARD || cardPlans(account.id) == 0) {
            "Installment plans are billed to this card. Move or delete them before changing its type." }
        require(previous?.type != "CARD" || account.type == AccountType.CARD || cardStatements(account.id) == 0) {
            "Statements are saved for this card. Delete them before changing its type." }
        require(previous?.type != "CARD" || account.type == AccountType.CARD || statementDrafts(account.id) == 0) {
            "A statement draft for this card is in review. Confirm or dismiss it before changing its type." }
        require(previous == null || previous.currency == account.currency || (references(account.id) == 0 && planReferences(account.id) == 0)) {
            "Currency can't change once the account has transactions or is used by bills, goals or plans." }
        account.linkedApps.forEach { pkg ->
            require(financeApp(pkg) || links().any { it.accountId == account.id && it.packageName == pkg }) { "Choose a finance app to link." }
        }
        val inserted = upsertAccount(AccountEntity(account.id, account.name.trim(), account.name.trim().lowercase(),
            account.type.name, account.cardType?.trim()?.takeIf { it.isNotEmpty() }, account.lastFour,
            account.freeTransfer, account.balanceMinor, account.balanceAsOf.toEpochMilliseconds(), account.dueDate,
            account.statementDate, account.archived, previous?.legacyPackage, previous?.preferencesImported ?: true,
            account.creditLimitMinor, account.excludedFromBalance, account.pinned, account.currency))
        val id = account.id.takeIf { it != 0L } ?: inserted
        clearLinks(id)
        insertLinks(account.linkedApps.map { AccountAppEntity(id, it, it in account.primaryApps) })
        account.primaryApps.forEach { clearPrimary(it, id) }
        if (previous != null && previous.name != account.name.trim()) enqueueAccountNames(id)
        return id
    }

    @androidx.room.Transaction
    suspend fun deleteAccount(id: Long) {
        require(references(id) == 0 && drafts().none { it.accountId == id || it.toAccountId == id }) { "Archive accounts that have transactions or drafts." }
        require(cardPlans(id) == 0) { "Archive cards that have installment plans billed to them." }
        clearLinks(id)
        clearStatements(id) // no foreign key: a deleted card's statements go with it
        clearStatementDrafts(id)
        removeAccount(id)
    }

    @androidx.room.Transaction
    suspend fun saveCategory(category: Category): Long {
        require(category.name.isNotBlank() && category.type != TransactionType.TRANSFER)
        require(category.budgetMinor == null || (category.type == TransactionType.EXPENSE && category.budgetMinor > 0))
        require(!category.countsAsFees || category.type == TransactionType.EXPENSE) { "Only an expense category can count as fees." }
        val previous = categoryById(category.id)
        require(previous == null || previous.type == category.type.name)
        require(previous?.name != "Other" || (category.name == "Other" && !category.archived)) { "Keep Other available." }
        val name = category.name.trim()
        require(categories().none { it.id != category.id && it.type == category.type.name && it.nameKey.equals(name, true) }) {
            "A ${category.type.name.lowercase()} category with that name already exists. Choose another name."
        }
        val parentId = category.parentId
        if (parentId != null) {
            val parent = categoryById(parentId)
            require(parent != null && parent.id != category.id && parent.type == category.type.name && parent.parentId == null) {
                "Choose a top-level ${category.type.name.lowercase()} category as the parent."
            }
            require(categories().none { it.parentId == category.id }) { "A category with sub-categories can't become a sub-category." }
        }
        val inserted = upsertCategory(CategoryEntity(category.id, name, name.lowercase(), category.type.name,
            category.archived, category.budgetMinor.takeIf { parentId == null }, previous?.preferencesImported ?: true, parentId,
            previous?.rollover ?: "RESET", previous?.rolloverStartDay, previous?.carryMinor ?: 0, category.countsAsFees).carryOnlyWithLimit())
        val id = category.id.takeIf { it != 0L } ?: inserted
        // A sub spends against its parent's budget, so it leaves any budget group.
        if (parentId != null) removeFromGroups(id)
        if (previous != null && previous.name != name) {
            moveCategoryTransactions(id, previous.name, previous.type, id, name)
            if (previous.type == "EXPENSE") moveCategoryBills(previous.name, name)
            enqueueCategoryRename(id)
        } else renameTransactions(id, name)
        return id
    }

    suspend fun categoryUsage(id: Long): LedgerRepository.CategoryUsage {
        val source = categoryById(id) ?: error("Category no longer exists.")
        return LedgerRepository.CategoryUsage(categoryTransactionCount(id, source.name, source.type),
            if (source.type == "EXPENSE") categoryBillCount(source.name) else 0)
    }

    @androidx.room.Transaction
    suspend fun deleteCategory(id: Long, destinationId: Long?) {
        val source = categoryById(id) ?: error("Category no longer exists.")
        require(source.name != "Other") { "Keep Other available." }
        val usage = categoryUsage(id)
        val destination = destinationId?.let { categoryById(it) }
        if (destinationId != null) require(destination != null && destination.id != source.id &&
            destination.type == source.type && !destination.archived) { "Choose an active category of the same type." }
        if (usage.transactions + usage.bills > 0) {
            requireNotNull(destination) { "Choose a category to move these records to." }
            require(destination.id != source.id && destination.type == source.type && !destination.archived) {
                "Choose an active category of the same type."
            }
            val affected = categoryTransactions(id, source.name, source.type)
            moveCategoryTransactions(id, source.name, source.type, destination.id, destination.name)
            if (source.type == "EXPENSE") moveCategoryBills(source.name, destination.name)
            affected.filter { it.status == "CONFIRMED" && it.currency == "PHP" }
                .forEach { enqueue(PendingChangeEntity(transactionId = it.id, operation = "UPSERT")) }
        }
        if (destination != null) moveCategoryTodos(id, destination.id)
        else require(categoryTodoCount(id) == 0) { "A spending mission uses this category. Change its category before deleting it." }
        promoteSubcategories(id)
        removeCategory(id)
    }

    @androidx.room.Transaction
    suspend fun confirmDraft(id: Long, entity: TransactionEntity): Long {
        val draft = draft(id) ?: error("Draft no longer exists.")
        require(entity.id == 0L && entity.status == "CONFIRMED")
        val saved = saveLocally(entity.copy(captureId = draft.captureId, identifiers = entity.identifiers ?: draft.identifiers))
        deleteDraft(id)
        return saved
    }

    @androidx.room.Transaction
    suspend fun importPreferences(balances: Map<String, ManualBalance>, budgets: Map<String, Long>) {
        seedCategories()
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
            if (!category.preferencesImported) upsertCategory(category.copy(budgetMinor = budget.takeIf { category.parentId == null }, preferencesImported = true))
        }
        seedCategories()
    }

    @androidx.room.Transaction
    suspend fun seedCategories() {
        if (categories().none { it.type == "EXPENSE" }) DEFAULT_EXPENSE_CATEGORIES.forEach { categoryForName(it, "EXPENSE") }
        if (categories().none { it.type == "INCOME" }) DEFAULT_INCOME_CATEGORIES.forEach { categoryForName(it, "INCOME") }
        categoryForName("Other", "EXPENSE")
        categoryForName("Other", "INCOME")
    }
}
