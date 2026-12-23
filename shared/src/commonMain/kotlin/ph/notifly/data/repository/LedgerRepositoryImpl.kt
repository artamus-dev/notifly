package ph.notifly.data.repository

import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ph.notifly.data.local.*
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository

class LedgerRepositoryImpl(private val dao: LedgerDao, private val preferences: AppPreferences) : LedgerRepository {
    private val initialization = Mutex()
    private var ready = false
    override suspend fun initialize() = initialization.withLock {
        if (!ready) {
            dao.initializeFinancialConfig()
            dao.importMonthlyBudgetPreference(preferences.monthlyBudget.first())
            dao.importPreferences(preferences.accountBalances.first(), preferences.categoryBudgets.first())
            preferences.clearLegacyLedgerPreferences()
            ready = true
        }
    }
    override fun observeAccounts() = combine(dao.observeAccounts(), dao.observeLinks()) { accounts, links ->
        accounts.map { it.toDomain(links) }
    }.onStart { initialize() }
    override fun observeCategories() = dao.observeCategories().map { it.map(CategoryEntity::toDomain) }.onStart { initialize() }
    override fun observeBudgetGroups() = combine(dao.observeBudgetGroups(), dao.observeBudgetGroupCategories()) { groups, members ->
        groups.map { group -> group.toDomain(members.filter { it.groupId == group.id }) }
    }.onStart { initialize() }
    override fun observeFinancialConfiguration() = dao.observeFinancialConfig().map { it.toDomain() }.onStart { initialize() }
    override fun observeDrafts() = dao.observeDrafts().map { it.map(CapturedDraftEntity::toDomain) }.onStart { initialize() }
    override suspend fun saveAccount(account: Account): Long { initialize(); return dao.saveAccount(account) }
    override suspend fun deleteAccount(id: Long) { initialize(); dao.deleteAccount(id) }
    override suspend fun saveCategory(category: Category): Long { initialize(); return dao.saveCategory(category) }
    override suspend fun categoryUsage(id: Long): LedgerRepository.CategoryUsage { initialize(); return dao.categoryUsage(id) }
    override suspend fun deleteCategory(id: Long, destinationId: Long?) { initialize(); dao.deleteCategory(id, destinationId) }
    override suspend fun saveBudgetGroup(group: BudgetGroup): Long { initialize(); return dao.saveGroup(group) }
    override suspend fun saveFinancialConfiguration(config: FinancialConfiguration) { initialize(); dao.saveFinancialConfiguration(config) }
    override suspend fun saveBudgetPlan(config: FinancialConfiguration, budgets: Map<Long, Long?>, groups: List<BudgetGroup>,
                                        rollovers: Map<Long, Rollover>) {
        initialize(); dao.saveBudgetPlan(config, budgets, groups, rollovers)
    }
    override suspend fun deleteDraft(id: Long) { initialize(); dao.deleteDraft(id) }
    override suspend fun restoreDraft(draft: CapturedDraft) { initialize(); dao.insertDraft(draft.toEntity()) }
    override suspend fun confirmDraft(id: Long, transaction: Transaction): Long {
        initialize(); return dao.confirmDraft(id, transaction.toEntity())
    }
}
