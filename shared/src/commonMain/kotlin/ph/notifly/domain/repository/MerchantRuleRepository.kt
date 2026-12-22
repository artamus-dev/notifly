package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.MerchantRule

/** Transactions a rule would match: [confirmed] are never changed; [waiting] need review and differ from the rule. */
data class RulePreview(val confirmed: Int, val waiting: Int)

interface MerchantRuleRepository {
    /** Every stored rule, including hidden learning candidates; callers filter with [MerchantRule.visible]. */
    fun observe(): Flow<List<MerchantRule>>

    /**
     * Saves a hand-set rule, or a learned rule's enabled state. A rule with the same pattern, match, type and app is
     * replaced in place, so a hand-set rule that names no app takes over a learned one.
     * @throws IllegalArgumentException if the pattern is blank, the type is a transfer or the category's type differs.
     */
    suspend fun save(rule: MerchantRule): Long

    suspend fun delete(id: Long)

    suspend fun preview(rule: MerchantRule): RulePreview

    /** Sets the rule's category on matching transactions that need review; returns how many changed. */
    suspend fun applyToWaiting(rule: MerchantRule): Int
}
