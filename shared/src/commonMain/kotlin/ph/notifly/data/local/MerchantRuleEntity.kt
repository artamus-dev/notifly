package ph.notifly.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ph.notifly.domain.model.MerchantMatch
import ph.notifly.domain.model.MerchantRule
import ph.notifly.domain.model.MerchantRuleSource
import ph.notifly.domain.model.TransactionType

// No foreign keys: a deleted category must leave the rule inert, and an FK would break LedgerDao.deleteCategory.
@Entity(tableName = "merchant_rules", indices = [Index(value = ["pattern", "match", "type", "sourceApp"], unique = true)])
data class MerchantRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    val match: String,
    val type: String,
    val categoryId: Long,
    val source: String,
    val enabled: Boolean,
    val settled: Boolean,
    val candidateId: Long?,
    val streak: Int,
    val learnedAtMillis: Long?,
    val accountId: Long? = null,
    // Empty, not null, for rules with no app: SQLite treats nulls as distinct, so the unique index would not apply.
    @ColumnInfo(defaultValue = "''") val sourceApp: String = "",
)

fun MerchantRuleEntity.toDomain() = MerchantRule(
    id = id,
    pattern = pattern,
    match = MerchantMatch.valueOf(match),
    type = TransactionType.valueOf(type),
    categoryId = categoryId,
    source = MerchantRuleSource.valueOf(source),
    enabled = enabled,
    settled = settled,
    candidateId = candidateId,
    streak = streak,
    learnedAtMillis = learnedAtMillis,
    accountId = accountId,
    sourceApp = sourceApp.ifEmpty { null },
)

fun MerchantRule.toEntity() = MerchantRuleEntity(
    id = id,
    pattern = pattern,
    match = match.name,
    type = type.name,
    categoryId = categoryId,
    source = source.name,
    enabled = enabled,
    settled = settled,
    candidateId = candidateId,
    streak = streak,
    learnedAtMillis = learnedAtMillis,
    accountId = accountId,
    sourceApp = sourceApp.orEmpty(),
)
