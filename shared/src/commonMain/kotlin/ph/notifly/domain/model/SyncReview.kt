package ph.notifly.domain.model

/** Largest integer JSON carries exactly; larger values are refused, never rounded. */
const val MAX_SYNC_INTEGER = 9_007_199_254_740_991L

/** The allow-listed content of a synced transaction, without any device-local ID. */
data class SyncContent(
    val title: String,
    val amountMinor: Long,
    val currency: String,
    val type: TransactionType,
    val category: String,
    val occurredAtMillis: Long,
    val feeMinor: Long,
) {
    fun sameAs(other: SyncContent): Boolean = normalized() == other.normalized()

    /** The server trims text, this app matches categories ignoring case, and a transfer's category is its own label. */
    fun normalized() = copy(title = title.syncTrim(), category = if (type == TransactionType.TRANSFER) "" else category.syncTrim().lowercase())
}

fun SyncTransaction.content() = SyncContent(title, amountMinor, currency, type, category, occurredAtMillis, feeMinor)

enum class SyncReviewKind {
    /** Recorded on another device and unknown here. */
    NEW,
    CHANGED,
    DELETED,
    /** Changed here and on another device since both last agreed. */
    BOTH_CHANGED,
    CHANGED_HERE_DELETED_THERE,
    DELETED_HERE_CHANGED_THERE,
    /** The server's version failed validation, so only its reason is kept. */
    INVALID;

    val isConflict get() = this == BOTH_CHANGED || this == CHANGED_HERE_DELETED_THERE || this == DELETED_HERE_CHANGED_THERE
}

/** A server version waiting for the person. Nothing here has touched the ledger. */
data class SyncReviewItem(
    val id: Long,
    /** The server revision this describes; a decision about an older one is refused. */
    val revision: Long,
    val kind: SyncReviewKind,
    val theirs: SyncContent?,
    val mine: Transaction?,
    /** Title of a transaction already here with the same amount, type and day. Only a hint; nothing is merged. */
    val possibleDuplicate: String? = null,
    val reason: String? = null,
)

/** What joining the server's ledger would do, with [matches] linked and so left out of the other counts and totals. */
data class MergePreview(
    val uploads: Int,
    val firstMillis: Long?,
    val lastMillis: Long?,
    /** Null when the exact total does not fit; it is never approximated. */
    val inMinor: Long?,
    val outMinor: Long?,
    val incoming: Int,
    /** Incoming transactions identical in every synced field to one here that the server does not know. */
    val matches: Int,
    val conflicts: Int,
    /** What would happen with the matches kept separate; null when there are none. */
    val separate: MergePreview? = null,
    /** Transactions the server still holds that were deleted, or moved out of the ledger, on this phone. */
    val deletions: Int = 0,
)

/** Why a value from the server cannot be used, or null when it can. */
fun syncContentProblem(title: String, amountMinor: Long, currency: String, type: String, category: String, occurredAtMillis: Long,
                       feeMinor: Long): String? = when {
    TransactionType.entries.none { it.name == type } -> "Unknown transaction type."
    currency != "PHP" -> "Only peso transactions can sync."
    syncTextLength(title) !in 1..1000 -> "The title is empty or too long."
    syncTextLength(category) !in 1..200 -> "The category is empty or too long."
    amountMinor !in 1..MAX_SYNC_INTEGER || feeMinor !in 0..MAX_SYNC_INTEGER - amountMinor -> "The amount is outside the exact range."
    feeMinor != 0L && type != TransactionType.TRANSFER.name -> "Only transfers can carry a fee."
    occurredAtMillis !in 0..8_640_000_000_000_000L -> "The date is outside the supported range."
    else -> null
}

private val presentationSequences = Regex("[^\uFE0E\uFE0F][\uFE0E\uFE0F]")

/** Trims as the server does: JavaScript String.trim. */
private fun String.syncTrim() = trim { char ->
    char in '\u0009'..'\u000D' || char in '\u2000'..'\u200A' || char in " \u00A0\u1680\u2028\u2029\u202F\u205F\u3000\uFEFF"
}

/** An account name as the server accepts it: trimmed and at most 200 characters. Null when nothing is left to send. */
fun syncAccountName(name: String): String? {
    val cut = name.syncTrim().take(200)
    return (if (cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1) else cut).syncTrim().ifEmpty { null }
}

/** Counts text as the server does: trimmed, then validator.js MaxLength. */
fun syncTextLength(text: String): Int {
    val trimmed = text.syncTrim()
    val pairs = (1 until trimmed.length).count { trimmed[it].isLowSurrogate() && trimmed[it - 1].isHighSurrogate() }
    return trimmed.length - pairs - presentationSequences.findAll(trimmed).count()
}
