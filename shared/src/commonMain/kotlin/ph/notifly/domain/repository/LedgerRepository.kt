package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.*

interface LedgerRepository {
    data class CategoryUsage(val transactions: Int, val bills: Int)
    suspend fun initialize()
    fun observeAccounts(): Flow<List<Account>>
    fun observeCategories(): Flow<List<Category>>
    fun observeBudgetGroups(): Flow<List<BudgetGroup>>
    fun observeFinancialConfiguration(): Flow<FinancialConfiguration>
    fun observeDrafts(): Flow<List<CapturedDraft>>
    suspend fun saveAccount(account: Account): Long
    suspend fun deleteAccount(id: Long)
    suspend fun saveCategory(category: Category): Long
    suspend fun categoryUsage(id: Long): CategoryUsage
    suspend fun deleteCategory(id: Long, destinationId: Long? = null)
    suspend fun saveBudgetGroup(group: BudgetGroup): Long
    suspend fun saveFinancialConfiguration(config: FinancialConfiguration)
    /** [rollovers] replaces the stored rollover of those categories; others keep theirs. */
    suspend fun saveBudgetPlan(config: FinancialConfiguration, budgets: Map<Long, Long?>, groups: List<BudgetGroup>,
        rollovers: Map<Long, Rollover> = emptyMap())
    suspend fun deleteDraft(id: Long)
    /** Puts back a draft [deleteDraft] removed, under its old ID. */
    suspend fun restoreDraft(draft: CapturedDraft)
    suspend fun confirmDraft(id: Long, transaction: Transaction): Long
}
