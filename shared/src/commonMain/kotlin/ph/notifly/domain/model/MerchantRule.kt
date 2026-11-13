package ph.notifly.domain.model

enum class MerchantMatch { EXACT, CONTAINS }

enum class MerchantRuleSource { LEARNED, MANUAL }

/**
 * A standing category choice for a merchant. [pattern] is already normalized by [normalizeMerchant].
 * Learned rules track a [candidateId] streak; they prefill only while [settled], and stay hidden until first learned.
 * A hand-set rule can also name [accountId] for captures from [sourceApp]; both are set or neither.
 */
data class MerchantRule(
    val id: Long = 0,
    val pattern: String,
    val match: MerchantMatch,
    val type: TransactionType,
    val categoryId: Long,
    val source: MerchantRuleSource,
    val enabled: Boolean = true,
    val settled: Boolean = source == MerchantRuleSource.MANUAL,
    val candidateId: Long? = null,
    val streak: Int = 0,
    val learnedAtMillis: Long? = null,
    val accountId: Long? = null,
    val sourceApp: String? = null,
) {
    /** Whether the rules screen lists it: every hand-set rule, and learned rules once they have been learned. */
    val visible: Boolean get() = source == MerchantRuleSource.MANUAL || learnedAtMillis != null

    fun matches(key: String): Boolean = when (match) {
        MerchantMatch.EXACT -> pattern == key
        MerchantMatch.CONTAINS -> pattern.isNotEmpty() && key.contains(pattern)
    }
}

/** Fallback titles capture sources write when no merchant could be read; they never name a merchant. */
const val FALLBACK_TITLE_PREFIX = "Payment from "

/** Case-folded, whitespace-collapsed text with punctuation trimmed from both ends; digits are kept. */
fun normalizeMerchant(text: String): String =
    text.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        .trim { !it.isLetterOrDigit() }

/** The merchant key of a transaction title, or null for blank and fallback titles. */
fun merchantKey(title: String): String? {
    if (title.trimStart().startsWith(FALLBACK_TITLE_PREFIX, ignoreCase = true)) return null
    return normalizeMerchant(title).takeIf { it.isNotEmpty() }
}

sealed interface RuleMatch {
    data class Found(val rule: MerchantRule) : RuleMatch
    /** Equally specific hand-set rules disagree; nothing is prefilled. */
    data class Conflict(val rules: List<MerchantRule>) : RuleMatch
    data object None : RuleMatch
}

/**
 * Picks the rule for [title]: hand-set rules beat learned ones; among hand-set rules the longest pattern wins,
 * and exact beats contains at equal length. Rules whose category is not in [activeCategoryIds] are inert.
 */
fun List<MerchantRule>.matchFor(title: String, type: TransactionType, activeCategoryIds: Set<Long>): RuleMatch {
    val key = merchantKey(title) ?: return RuleMatch.None
    val live = filter { it.enabled && it.settled && it.type == type && it.categoryId in activeCategoryIds && it.matches(key) }
    val manual = live.filter { it.source == MerchantRuleSource.MANUAL }
    if (manual.isEmpty()) return live.firstOrNull()?.let { RuleMatch.Found(it) } ?: RuleMatch.None
    val best = mostSpecific(manual)
    return if (best.map { it.categoryId }.distinct().size == 1) RuleMatch.Found(best.first()) else RuleMatch.Conflict(best)
}

/** The longest patterns, keeping only exact ones when any exact rule ties. */
private fun mostSpecific(rules: List<MerchantRule>): List<MerchantRule> {
    val longest = rules.maxOf { it.pattern.length }
    val top = rules.filter { it.pattern.length == longest }
    return top.filter { it.match == MerchantMatch.EXACT }.ifEmpty { top }
}

/**
 * The account a hand-set rule names for [title] captured from [sourceApp], picked like [matchFor];
 * null when none applies or equally specific rules name different accounts.
 * Rules whose account is not in [usableAccountIds] (open and linked to [sourceApp]) are inert.
 */
fun List<MerchantRule>.accountFor(title: String, type: TransactionType, sourceApp: String, usableAccountIds: Set<Long>): Long? {
    val key = merchantKey(title) ?: return null
    val live = filter { it.enabled && it.source == MerchantRuleSource.MANUAL && it.type == type && it.sourceApp == sourceApp &&
        it.accountId in usableAccountIds && it.matches(key) }
    if (live.isEmpty()) return null
    return mostSpecific(live).map { it.accountId }.distinct().singleOrNull()
}

/** Confirmations in a row with one category that turn a learned candidate into a prefilling rule. */
const val LEARN_STREAK = 2

/**
 * The learned exact rule after one confirmation of [categoryId] for [key], or null when nothing changes.
 * [categoryId] is null when the confirmation used no usable category (such as Other); it breaks the streak.
 * Hand-set and disabled rules never change.
 */
fun learnStep(existing: MerchantRule?, key: String, type: TransactionType, categoryId: Long?, nowMillis: Long): MerchantRule? {
    if (existing != null && (existing.source == MerchantRuleSource.MANUAL || !existing.enabled)) return null
    if (existing == null) {
        if (categoryId == null) return null
        return MerchantRule(pattern = key, match = MerchantMatch.EXACT, type = type, categoryId = categoryId,
            source = MerchantRuleSource.LEARNED, settled = false, candidateId = categoryId, streak = 1)
    }
    // Capped so repeat confirmations of a settled rule change nothing and write nothing.
    val streak = if (categoryId != null && categoryId == existing.candidateId) (existing.streak + 1).coerceAtMost(LEARN_STREAK)
        else if (categoryId == null) 0 else 1
    val next = if (categoryId != null && streak >= LEARN_STREAK) {
        existing.copy(categoryId = categoryId, settled = true, candidateId = categoryId, streak = streak,
            learnedAtMillis = existing.learnedAtMillis ?: nowMillis)
    } else {
        existing.copy(candidateId = categoryId, streak = streak,
            settled = existing.settled && categoryId == existing.categoryId,
            categoryId = if (existing.learnedAtMillis == null && categoryId != null) categoryId else existing.categoryId)
    }
    return next.takeIf { it != existing }
}
