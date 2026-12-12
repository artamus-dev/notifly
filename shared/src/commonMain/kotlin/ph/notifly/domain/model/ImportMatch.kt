package ph.notifly.domain.model

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs

enum class ImportMatchKind { NEW, MATCHED, POSSIBLE_DUPLICATE }

/** What agreed between an imported row and an existing transaction; amount alone is never listed as proof. */
enum class ImportEvidence(val label: String) {
    REFERENCE("Same reference"), ACCOUNT("Same account"), CURRENCY("Same currency"), AMOUNT("Same amount"),
    DATE("Date within a day"), MERCHANT("Similar merchant"),
}

data class ImportMatch(val kind: ImportMatchKind, val existing: Transaction? = null, val evidence: List<ImportEvidence> = emptyList())

private const val MIN_MERCHANT_KEY = 3

private fun String.merchantKey() = lowercase().filter(Char::isLetterOrDigit)

private fun Transaction.day(zone: TimeZone) = occurredAt.toLocalDateTime(zone).date.toEpochDays()

/**
 * Matches [row] against [existing] on one account and currency. A shared reference, or amount and date within a
 * calendar day with a similar merchant, is MATCHED. Amount and date without a merchant agreement is only a
 * POSSIBLE_DUPLICATE. Amount alone, or a reference with a different amount, never matches.
 */
fun classifyImport(row: Transaction, existing: List<Transaction>, zone: TimeZone = TimeZone.currentSystemDefault()): ImportMatch {
    val rowKey = row.title.merchantKey()
    var best: ImportMatch? = null
    for (other in existing) {
        if (other.accountId != row.accountId || other.currency != row.currency || other.amountMinor != row.amountMinor ||
            other.type != row.type) continue
        val base = listOf(ImportEvidence.ACCOUNT, ImportEvidence.CURRENCY, ImportEvidence.AMOUNT)
        val sameReference = row.hasDuplicateReference(other)
        val nearDate = abs(row.day(zone) - other.day(zone)) <= 1
        val otherKey = other.title.merchantKey()
        // Very short names would match almost anything and silently skip a real row.
        val merchant = rowKey.length >= MIN_MERCHANT_KEY && otherKey.length >= MIN_MERCHANT_KEY && (rowKey in otherKey || otherKey in rowKey)
        val candidate = when {
            sameReference -> ImportMatch(ImportMatchKind.MATCHED, other,
                listOf(ImportEvidence.REFERENCE) + base + listOfNotNull(ImportEvidence.DATE.takeIf { nearDate }, ImportEvidence.MERCHANT.takeIf { merchant }))
            nearDate && merchant -> ImportMatch(ImportMatchKind.MATCHED, other, base + ImportEvidence.DATE + ImportEvidence.MERCHANT)
            nearDate -> ImportMatch(ImportMatchKind.POSSIBLE_DUPLICATE, other, base + ImportEvidence.DATE)
            else -> null
        }
        if (candidate != null && (best == null || candidate.kind == ImportMatchKind.MATCHED && best.kind != ImportMatchKind.MATCHED)) best = candidate
    }
    return best ?: ImportMatch(ImportMatchKind.NEW)
}
