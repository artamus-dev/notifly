package ph.notifly.domain.model

const val MAX_SPLIT_LINES = 10

/**
 * One allocation line of a split purchase; date, account, title and review status stay shared by every line.
 * [rowId] names the stored row this line continues, so removing or reordering lines never moves values between rows;
 * null adds a new row. The first line always continues the anchor.
 */
data class SplitLine(val amountMinor: Long, val category: String, val categoryId: Long?, val note: String, val rowId: Long? = null)

/** Why [this] can't be allocated, or null for an ordinary income or expense. Capture identifiers are allowed: the anchor line keeps them. */
fun Transaction.splitBlocker(): String? = when {
    id <= 0 -> "Save this transaction before splitting it."
    type == TransactionType.TRANSFER || toAccountId != null || feeMinor != 0L -> "Transfers can't be split."
    status != TransactionStatus.CONFIRMED && status != TransactionStatus.NEEDS_REVIEW -> "Resolve this duplicate before splitting it."
    todoId != null -> "This transaction is tagged to a mission and can't be split."
    else -> null
}

/** Why [lines] can't allocate [totalMinor] exactly, or null. A split needs at least [minimum] lines. */
fun splitLineError(totalMinor: Long, lines: List<SplitLine>, minimum: Int = 2): String? {
    if (lines.size < minimum) return "Add at least $minimum lines."
    if (lines.size > MAX_SPLIT_LINES) return "A split can have at most $MAX_SPLIT_LINES lines."
    var remaining = totalMinor
    for (line in lines) {
        if (line.amountMinor <= 0) return "Every line needs an amount above zero."
        if (line.amountMinor > remaining) return "The lines add up to more than the purchase."
        remaining -= line.amountMinor
    }
    return if (remaining == 0L) null else "The lines add up to less than the purchase."
}

/** What is left to allocate, or null when an amount is missing or the sum overflows; negative means over-allocated. */
fun splitRemaining(totalMinor: Long, amounts: List<Long?>): Long? {
    var remaining = totalMinor
    for (amount in amounts) {
        if (amount == null || amount < 0) return null
        if (remaining < Long.MIN_VALUE + amount) return null
        remaining -= amount
    }
    return remaining
}
