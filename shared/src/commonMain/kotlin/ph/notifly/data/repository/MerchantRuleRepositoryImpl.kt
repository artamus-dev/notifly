package ph.notifly.data.repository

import androidx.room.Transactor.SQLiteTransactionType
import androidx.room.useWriterConnection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.TransactionDao
import ph.notifly.data.local.TransactionEntity
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.domain.model.MerchantRule
import ph.notifly.domain.model.MerchantRuleSource
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.merchantKey
import ph.notifly.domain.repository.MerchantRuleRepository
import ph.notifly.domain.repository.RulePreview

class MerchantRuleRepositoryImpl(
    private val dao: TransactionDao,
    private val database: AppDatabase? = null,
) : MerchantRuleRepository {

    override fun observe(): Flow<List<MerchantRule>> = dao.observeMerchantRules().map { rows -> rows.map { it.toDomain() } }

    override suspend fun save(rule: MerchantRule): Long {
        require(rule.pattern.isNotBlank()) { "Enter a merchant name." }
        require(rule.type != TransactionType.TRANSFER)
        val category = requireNotNull(dao.categoryById(rule.categoryId)) { "Choose a category." }
        require(category.type == rule.type.name) { "Choose a category." }
        val stored = if (rule.id != 0L) dao.merchantRules(rule.type.name).find { it.id == rule.id } else null
        require(!category.archived || stored?.categoryId == rule.categoryId) { "Choose an active category." }
        require((rule.accountId == null) == (rule.sourceApp == null)) { "Choose an app and an account." }
        if (rule.accountId != null) {
            require(rule.source == MerchantRuleSource.MANUAL)
            require(rule.accountId == stored?.accountId && rule.sourceApp == stored.sourceApp ||
                rule.accountId in dao.linkedAccountIds(rule.sourceApp!!)) { "Choose an account linked to this app." }
        }
        // REPLACE also removes another row with the same pattern, match, type and app, so a hand-set rule takes over.
        return dao.putMerchantRule(rule.toEntity())
    }

    override suspend fun delete(id: Long) = dao.deleteMerchantRule(id)

    override suspend fun preview(rule: MerchantRule): RulePreview {
        val rows = matching(rule)
        return RulePreview(confirmed = rows.count { it.status == "CONFIRMED" },
            waiting = rows.count { it.status == "NEEDS_REVIEW" && it.categoryId != rule.categoryId })
    }

    override suspend fun applyToWaiting(rule: MerchantRule): Int = atomically {
        val rows = matching(rule).filter { it.status == "NEEDS_REVIEW" && it.categoryId != rule.categoryId }
        rows.forEach { dao.saveLocally(it.copy(categoryId = rule.categoryId)) }
        rows.size
    }

    private suspend fun matching(rule: MerchantRule): List<TransactionEntity> =
        dao.ruleCandidates(rule.type.name).filter { row -> merchantKey(row.title)?.let(rule::matches) == true }

    private suspend fun <T> atomically(block: suspend () -> T): T {
        if (database == null) return block()
        return database.useWriterConnection { connection -> connection.withTransaction(SQLiteTransactionType.IMMEDIATE) { block() } }
    }
}
